package com.horigin.app.capsule

import android.annotation.SuppressLint
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Parcelable
import java.lang.reflect.InvocationTargetException

/**
 * Attaches HONOR's own Magic Capsule data to a notification that H Origin posts itself.
 *
 * MagicOS ships the classes below in its framework (they are not in the public Android SDK), so
 * everything is looked up by reflection and is simply absent on other phones. The class, method
 * and key names are facts about the HONOR system that HONOR SystemUI reads; this file is written
 * from those facts only, not copied from another app.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
object HonorCapsule {
    private const val CLS_DATA = "com.hihonor.android.app.CapsuleData"
    private const val CLS_EXTRA = "com.hihonor.android.app.CapsuleData\$ExtraData"
    private const val CLS_STATUS = "com.hihonor.android.app.CapsuleData\$StatusBarData"
    private const val CLS_NOTIF_EX = "com.hihonor.android.app.NotificationEx"

    /** Notification feature key under which SystemUI looks for the capsule data. */
    private const val FEATURE_CAPSULE = "smart_island_capsule_data"

    /** Marks the notification as a capsule "business" event. */
    private const val FEATURE_KEY_STEP = "is_capsule_business_key_step"

    /** Capsule layout: app icon + one line of text. */
    private const val TEMPLATE_ICON_TEXT = "image_text"

    /** Same, plus a clock that the system itself keeps running. */
    private const val TEMPLATE_ICON_TEXT_TIMER = "image_text_timer"

    private const val CAPSULE_TYPE_BUSINESS = 1

    /** Show in immersive apps (1) and while another app is open (4). */
    private const val SHOW_IMMERSIVE_AND_IN_APP = 1 or 4

    /** Primary/left icon setter names across MagicOS versions on CapsuleData and StatusBarData. */
    private val PRIMARY_ICON_SETTERS = listOf(
        "setFirstIcon",
        "setIcon",
        "setSmallIcon",
        "setHeadIcon",
        "setAppIcon",
        "setBusinessIcon",
        "setStatusBarIcon",
        "setLeftIcon",
    )

    private class Api(
        val data: Class<*>,
        val extra: Class<*>,
        val status: Class<*>,
        val notifEx: Class<*>,
    )

    private val api: Api? by lazy {
        try {
            Api(
                Class.forName(CLS_DATA),
                Class.forName(CLS_EXTRA),
                Class.forName(CLS_STATUS),
                Class.forName(CLS_NOTIF_EX),
            )
        } catch (e: Throwable) {
            null
        }
    }

    /** True when this phone's framework has the HONOR capsule classes. */
    fun available(): Boolean = api != null

    /** Setter names this firmware offers, for the debug log (no user data). */
    fun capabilities(): List<String> {
        val a = api ?: return emptyList()
        return listOf("data" to a.data, "status" to a.status, "extra" to a.extra).map { (name, cls) ->
            name + ": " + cls.methods.map { it.name }.filter { it.startsWith("set") }.distinct().sorted().joinToString(" ")
        }
    }

    /** A running clock: epoch time it counts from, or counts down to. */
    class Clock(val epochMs: Long, val countDown: Boolean)

    /** Extra looks on top of the basic capsule; every part is skipped when the firmware lacks it. */
    class Rich(
        /** Values not yet confirmed on a real phone: SystemUI could refuse the whole capsule. */
        val experimental: Boolean,
        val background: Int,
        val clock: Clock?,
    )

    sealed class Result {
        object Attached : Result()
        object NotAvailable : Result()
        class Failed(val reason: String) : Result()
    }

    /**
     * Writes the capsule data into [notification] (before it is posted). Optional setters that a
     * MagicOS version lacks are skipped; the required ones throw and are reported as [Result.Failed].
     */
    fun attach(
        notification: Notification,
        appName: String,
        mainText: String,
        subText: String,
        icon: Bitmap?,
        color: Int,
        holdMs: Long?,
        rich: Rich?,
    ): Result {
        val a = api ?: return Result.NotAvailable
        return try {
            val iconObj = icon?.let { Icon.createWithBitmap(it) }
            val status = a.status.getDeclaredConstructor().newInstance()
            optional(status, "setBusinessName", String::class.java, appName.take(16))
            optional(status, "setDegreeLevel", Int::class.javaPrimitiveType!!, 1)
            // Tapping the capsule should expand its card instead of opening the app (inferred from the name).
            optional(status, "setClickOpenActivity", Boolean::class.javaPrimitiveType!!, false)
            if (subText.isNotBlank()) optional(status, "setSubText", CharSequence::class.java, subText)
            if (holdMs != null) optional(status, "setDisplayDuration", Long::class.javaPrimitiveType!!, holdMs)
            if (icon != null && iconObj != null) attachPrimaryIcon(status, iconObj, icon)

            val hasClock = rich != null && applyRichStatus(status, rich)

            val extra = a.extra.getDeclaredConstructor().newInstance()
            a.extra.getMethod("setStatusBarData", a.status).invoke(extra, status)

            val data = a.data.getDeclaredConstructor().newInstance()
            a.data.getMethod("setStatusBarTemplate", String::class.java)
                .invoke(data, if (hasClock) TEMPLATE_ICON_TEXT_TIMER else TEMPLATE_ICON_TEXT)
            optional(data, "setBrandColor", Int::class.javaPrimitiveType!!, color)
            if (rich?.experimental == true) optional(data, "setCustomBrandColor", Int::class.javaPrimitiveType!!, rich.background)
            if (icon != null && iconObj != null) attachPrimaryIcon(data, iconObj, icon)
            val lines: Array<Any?> = arrayOf(arrayOf(mainText))
            a.data.getMethod("setMainContent", Array<String>::class.java).invoke(data, *lines)
            optional(data, "setMainText", CharSequence::class.java, mainText)
            a.data.getMethod("setExtraData", a.extra).invoke(data, extra)

            a.notifEx.getMethod(
                "setHnFeature",
                Notification::class.java,
                String::class.java,
                Parcelable::class.java,
            ).invoke(null, notification, FEATURE_CAPSULE, data)
            a.notifEx.getMethod(
                "setHnFeature",
                Notification::class.java,
                String::class.java,
                String::class.java,
            ).invoke(null, notification, FEATURE_KEY_STEP, "true")
            Result.Attached
        } catch (e: Throwable) {
            val cause = (e as? InvocationTargetException)?.targetException ?: e
            Result.Failed(cause.javaClass.simpleName)
        }
    }

    /** Returns true when the system clock was set, so the timer template can be used. */
    private fun applyRichStatus(status: Any, rich: Rich): Boolean {
        val int = Int::class.javaPrimitiveType!!
        val bool = Boolean::class.javaPrimitiveType!!
        optional(status, "setTextChangeNeedAnim", bool, true)
        if (!rich.experimental) return false
        optional(status, "setCapsuleType", int, CAPSULE_TYPE_BUSINESS)
        optional(status, "setDynamicCardShowFlag", int, SHOW_IMMERSIVE_AND_IN_APP)
        val clock = rich.clock ?: return false
        return try {
            status.javaClass.getMethod("setChronometer", bool, Long::class.javaPrimitiveType)
                .invoke(status, clock.countDown, clock.epochMs)
            optional(status, "setTimePause", bool, false)
            true
        } catch (e: Throwable) {
            false
        }
    }

    private fun attachPrimaryIcon(target: Any, iconObj: Icon, bitmap: Bitmap) {
        for (setter in PRIMARY_ICON_SETTERS) {
            if (!optional(target, setter, Icon::class.java, iconObj)) {
                optional(target, setter, Bitmap::class.java, bitmap)
            }
        }
    }

    private fun optional(target: Any, name: String, type: Class<*>, value: Any?): Boolean = try {
        target.javaClass.getMethod(name, type).invoke(target, value)
        true
    } catch (e: Throwable) {
        false
    }
}
