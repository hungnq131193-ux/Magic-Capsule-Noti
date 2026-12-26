package com.horigin.app.core

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/**
 * From Android 15 the system swaps the text of notifications it finds sensitive for a fixed sentence before handing
 * them to a listener it does not trust. A listener whose app the user has linked to a nearby device is trusted
 * (`NotificationManagerService.isAppTrustedNotificationListenerService`); trust is worked out when the listener binds,
 * so it must be bound anew after every change here. The linked device itself is never contacted.
 *
 * The other way needs no device: "Enhanced notifications" in the phone's settings is what marks texts as sensitive, so
 * with it off nothing is hidden. Not every phone has that page.
 */
object FullContent {
    private const val KEY_HIDDEN = "hidden_count"
    private const val KEY_ERROR = "link_error"

    private fun prefs(context: Context) = context.getSharedPreferences("full_content", Context.MODE_PRIVATE)

    fun isSupported(context: Context): Boolean = Build.VERSION.SDK_INT >= 35 &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    /** Notifications that arrived without their text since the link last changed. */
    fun hiddenCount(context: Context): Int = prefs(context).getInt(KEY_HIDDEN, 0)

    fun noteHidden(context: Context) {
        prefs(context).edit().putInt(KEY_HIDDEN, hiddenCount(context) + 1).apply()
    }

    fun resetHidden(context: Context) {
        prefs(context).edit().clear().apply()
    }

    fun lastError(context: Context): String = prefs(context).getString(KEY_ERROR, null).orEmpty()

    fun noteError(context: Context, error: String) {
        prefs(context).edit().putString(KEY_ERROR, error).apply()
    }

    fun hasAssistantPage(context: Context): Boolean = assistantPage().resolveActivity(context.packageManager) != null

    fun assistantPage() = Intent(Settings.ACTION_NOTIFICATION_ASSISTANT_SETTINGS)

    fun isLinked(context: Context): Boolean = Build.VERSION.SDK_INT >= 35 && try {
        manager(context)?.myAssociations.orEmpty().isNotEmpty()
    } catch (_: RuntimeException) {
        false
    }

    /** The system lists what is nearby (Bluetooth and Wi-Fi) and the user picks one; [onPending] must open that dialog. */
    fun link(context: Context, onPending: (IntentSender) -> Unit, onLinked: () -> Unit, onFailed: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 35) return
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = onPending(intentSender)
            override fun onAssociationCreated(associationInfo: AssociationInfo) = onLinked()
            override fun onFailure(error: CharSequence?) = onFailed(error?.toString().orEmpty())
        }
        try {
            val cdm = manager(context) ?: return onFailed("no service")
            // No filter: every kind of device nearby is listed.
            cdm.associate(AssociationRequest.Builder().build(), context.mainExecutor, callback)
        } catch (e: RuntimeException) {
            onFailed(e.javaClass.simpleName)
        }
    }

    fun unlink(context: Context) {
        if (Build.VERSION.SDK_INT < 35) return
        try {
            manager(context)?.let { cdm -> cdm.myAssociations.forEach { cdm.disassociate(it.id) } }
        } catch (e: RuntimeException) {
            DebugLog.log("Full") { "unlink failed: ${e.javaClass.simpleName}" }
        }
    }

    private fun manager(context: Context) = context.getSystemService(CompanionDeviceManager::class.java)
}
