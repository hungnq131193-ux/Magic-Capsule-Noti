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
        degreeLevel: Int = 1,
    ): Result {
        val a = api ?: return Result.NotAvailable
        return try {
            val iconObj = icon?.let { Icon.createWithBitmap(it) }
            val status = a.status.getDeclaredConstructor().newInstance()
            optional(status, "setBusinessName", String::class.java, appName.take(16))
            optional(status, "setDegreeLevel", Int::class.javaPrimitiveType!!, degreeLevel)
            // Tapping the capsule should expand its card instead of opening the app (inferred from the name).
            optional(status, "setClickOpenActivity", Boolean::class.javaPrimitiveType!!, false)
            if (subText.isNotBlank()) optional(status, "setSubText", CharSequence::class.java, subText)
            if (holdMs != null) optional(status, "setDisplayDuration", Long::class.javaPrimitiveType!!, holdMs)
            if (icon != null && iconObj != null) attachPrimaryIcon(status, iconObj, icon)

            val extra = a.extra.getDeclaredConstructor().newInstance()
            a.extra.getMethod("setStatusBarData", a.status).invoke(extra, status)

            val data = a.data.getDeclaredConstructor().newInstance()
            a.data.getMethod("setStatusBarTemplate", String::class.java).invoke(data, TEMPLATE_ICON_TEXT)
            optional(data, "setBrandColor", Int::class.javaPrimitiveType!!, color)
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
