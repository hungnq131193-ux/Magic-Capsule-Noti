package com.horigin.app.capsule

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.sources.NotifListener

/** Reads texts, pictures, times and buttons out of another app's notification. Keeps nothing. */
internal object NotifReader {
    /** The countdown stays this long after the arrival time, then the capsule ends. */
    const val ETA_GRACE_MS = 60_000L
    private const val ETA_MAX_MS = 3 * 60 * 60_000L
    private const val MAX_SOURCE_ACTIONS = 3
    const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"

    data class ExtractedText(
        val title: String,
        val body: String,
        val messageCount: Int,
        /** The title is the name of a person, not a headline. */
        val isPerson: Boolean,
    )

    /**
     * Arrival time of a delivery or ride, or 0: the source's own future `when`, else "còn N phút" in
     * its text counted from when the source posted it.
     */
    fun arrivalAt(
        now: Long,
        postTime: Long,
        n: Notification,
        hasChronometer: Boolean,
        text: ExtractedText,
    ): Long {
        val sourceWhen = n.`when`
        if (!hasChronometer && sourceWhen - now in ETA_GRACE_MS..ETA_MAX_MS &&
            (n.category == Notification.CATEGORY_NAVIGATION || CapsuleLook.isTrip(text.title, text.body))
        ) {
            return sourceWhen
        }
        val minutes = CapsuleLook.etaMinutes(text.title, text.body) ?: return 0L
        return (postTime + minutes * 60_000L).takeIf { it > now } ?: 0L
    }

    /** Reply (with its quick replies) and Mark-as-read buttons of the source, at most three. */
    fun sourceActions(n: Notification): List<Notification.Action> =
        n.actions.orEmpty().filter { a ->
            a.actionIntent != null && (
                !a.remoteInputs.isNullOrEmpty() ||
                    a.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY ||
                    a.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ ||
                    CapsuleLook.isReplyOrReadLabel(a.title?.toString().orEmpty())
                )
        }.take(MAX_SOURCE_ACTIONS)

    /** Buttons of a call. [hangUp] ends a call that is already on; it says the phone is not (only) ringing. */
    class CallActions(val answer: PendingIntent?, val decline: PendingIntent?, val hangUp: PendingIntent?, val labels: List<String>)

    /** Reads them from CallStyle, or from the labels of the buttons when the app draws its own. */
    fun callActions(n: Notification): CallActions {
        fun extraIntent(key: String): PendingIntent? = try {
            BundleCompat.getParcelable(n.extras, key, PendingIntent::class.java)
        } catch (_: RuntimeException) {
            null
        }
        val actions = n.actions.orEmpty().filter { it.actionIntent != null && it.remoteInputs.isNullOrEmpty() }
        fun labelled(fits: (String) -> Boolean) = actions.firstOrNull { fits(it.title?.toString().orEmpty()) }?.actionIntent
        return CallActions(
            answer = extraIntent(EXTRA_ANSWER_INTENT) ?: labelled(CapsuleLook::isAnswerCallLabel),
            decline = extraIntent(EXTRA_DECLINE_INTENT) ?: labelled(CapsuleLook::isDeclineCallLabel),
            hangUp = extraIntent(EXTRA_HANG_UP_INTENT) ?: labelled(CapsuleLook::isHangUpLabel),
            labels = actions.map { it.title?.toString().orEmpty() },
        )
    }

    /** Picture of the latest sender in a MessagingStyle conversation or of the caller. */
    fun senderPicture(context: Context, extras: Bundle): Bitmap? = try {
        val latest = parcelableArray(extras, Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle
        val person = latest?.let { BundleCompat.getParcelable(it, "sender_person", Person::class.java) }
            ?: BundleCompat.getParcelable(extras, "android.callPerson", Person::class.java)
        AppIdentity.iconToBitmap(context, person?.icon)
    } catch (_: RuntimeException) {
        null
    }

    fun hasActiveNonSummaryChild(summarySbn: StatusBarNotification): Boolean {
        val groupKey = summarySbn.groupKey ?: return false
        val list = NotifListener.activeNotificationsSnapshot() ?: return false
        return list.any { other ->
            other.key != summarySbn.key &&
                other.packageName == summarySbn.packageName &&
                other.groupKey == groupKey &&
                (other.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
        }
    }

    /**
     * Extracts `(title, body, messageCount)` across MessagingStyle (`EXTRA_MESSAGES`,
     * `EXTRA_HISTORIC_MESSAGES`, media attachments), BigTextStyle, InboxStyle, publicVersion,
     * `tickerText`, and custom `RemoteViews` (`headsUpContentView`, `bigContentView`, `contentView`).
     */
    fun extractNotificationText(
        context: Context,
        pkg: String,
        n: Notification,
        extras: Bundle,
    ): ExtractedText {
        var msgSender = ""
        var msgBody = ""
        val messages = parcelableArray(extras, Notification.EXTRA_MESSAGES)
            ?: parcelableArray(extras, Notification.EXTRA_HISTORIC_MESSAGES)
        val latest = messages?.lastOrNull() as? Bundle
        if (latest != null) {
            msgBody = text(latest, "text")
            if (msgBody.isEmpty()) {
                val mime = latest.getString("type").orEmpty().lowercase()
                msgBody = when {
                    mime.startsWith("image/") -> context.getString(R.string.capsule_attachment_image)
                    mime.startsWith("audio/") -> context.getString(R.string.capsule_attachment_audio)
                    mime.startsWith("video/") -> context.getString(R.string.capsule_attachment_video)
                    else -> ""
                }
            }
            msgSender = text(latest, "sender")
            if (msgSender.isEmpty()) {
                val person = try {
                    BundleCompat.getParcelable(latest, "sender_person", Person::class.java)
                } catch (_: RuntimeException) {
                    null
                }
                msgSender = person?.name?.toString().orEmpty().trim()
            }
        }

        val convTitle = text(extras, Notification.EXTRA_CONVERSATION_TITLE)
        var rawTitle = when {
            convTitle.isNotEmpty() && msgSender.isNotEmpty() && convTitle != msgSender -> "$convTitle · $msgSender"
            msgSender.isNotEmpty() -> msgSender
            else -> text(extras, Notification.EXTRA_TITLE).ifEmpty { text(extras, Notification.EXTRA_TITLE_BIG) }
        }

        val inboxLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val inboxLast = inboxLines?.lastOrNull()?.toString().orEmpty().trim()
        var rawBody = msgBody
            .ifEmpty { text(extras, Notification.EXTRA_BIG_TEXT) }
            .ifEmpty { inboxLast }
            .ifEmpty { text(extras, Notification.EXTRA_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_SUB_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_SUMMARY_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_INFO_TEXT) }
            .ifEmpty { n.tickerText?.toString().orEmpty().trim() }

        if (rawTitle.isEmpty() && rawBody.isEmpty()) {
            val pub = n.publicVersion?.extras
            if (pub != null) {
                rawTitle = text(pub, Notification.EXTRA_TITLE)
                rawBody = text(pub, Notification.EXTRA_TEXT).ifEmpty { text(pub, Notification.EXTRA_SUB_TEXT) }
            }
        }

        if (rawTitle.isEmpty() && rawBody.isEmpty()) {
            val remoteLines = extractRemoteViewsText(context, pkg, n)
            if (remoteLines.isNotEmpty()) {
                rawTitle = remoteLines.first()
                rawBody = remoteLines.drop(1).joinToString(" · ")
            }
        }

        val count = maxOf(messages?.size ?: 0, inboxLines?.size ?: 0)
        return ExtractedText(rawTitle, rawBody, count, isPerson = msgSender.isNotEmpty())
    }

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsText(context: Context, pkg: String, n: Notification): List<String> {
        val views: List<RemoteViews> = listOfNotNull(n.headsUpContentView, n.bigContentView, n.contentView)
        if (views.isEmpty()) return emptyList()
        val pkgCtx = try {
            context.createPackageContext(pkg, 0)
        } catch (_: Exception) {
            context
        }
        val parent = FrameLayout(context)
        for (rv in views) {
            val collected = ArrayList<String>()
            try {
                val root = rv.apply(pkgCtx, parent)
                collectTextViews(root, collected)
            } catch (_: Throwable) {
                // Ignore custom view inflation errors across OEM resource tables.
            }
            if (collected.isNotEmpty()) return collected.distinct()
        }
        return emptyList()
    }

    private fun collectTextViews(view: View?, out: MutableList<String>) {
        if (view == null || view.visibility == View.GONE || out.size >= 4) return
        if (view is TextView) {
            val t = view.text?.toString().orEmpty().trim()
            if (t.isNotEmpty()) out.add(t)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
                if (out.size >= 4) return
            }
        }
    }

    private fun parcelableArray(extras: Bundle, key: String): Array<Parcelable>? = try {
        BundleCompat.getParcelableArray(extras, key, Parcelable::class.java)
    } catch (_: RuntimeException) {
        null
    }

    private fun text(extras: Bundle, key: String): String =
        extras.getCharSequence(key)?.toString().orEmpty().trim()

    /** The system's own placeholder for a hidden one-time code. */
    val redactedText: String? by lazy {
        try {
            val res = Resources.getSystem()
            val id = res.getIdentifier("redacted_notification_message", "string", "android")
            if (id != 0) res.getString(id) else null
        } catch (_: Exception) {
            null
        }
    }
}
