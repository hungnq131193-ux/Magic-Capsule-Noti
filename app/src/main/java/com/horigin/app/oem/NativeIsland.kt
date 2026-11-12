package com.horigin.app.oem

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.horigin.app.R
import com.horigin.app.core.DebugLog

/**
 * The phone maker's own "island" feature, picked automatically from the device brand, with the
 * steps to switch it off so it does not show next to H Origin. An app cannot change these system
 * switches itself; it can only take the user to Settings.
 */
object NativeIsland {
    data class Info(
        /** Brand group as shown to the user, e.g. "HONOR (MagicOS)". */
        val brand: String,
        /** Name of the built-in island feature on this brand. */
        val feature: Int,
        /** How to switch it off. */
        val steps: Int,
        /** True when the steps come from the maker's own support pages. */
        val verified: Boolean,
    )

    /** Null when the brand has no built-in island this app knows about. */
    fun detect(): Info? {
        val id = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        fun has(vararg names: String) = names.any { id.contains(it) }
        return when {
            has("honor") ->
                Info("HONOR (MagicOS)", R.string.native_honor, R.string.native_honor_steps, verified = true)
            has("vivo", "iqoo") ->
                Info("vivo / iQOO (OriginOS)", R.string.native_vivo, R.string.native_vivo_steps, verified = false)
            has("xiaomi", "redmi", "poco") ->
                Info("Xiaomi / Redmi / POCO (HyperOS)", R.string.native_xiaomi, R.string.native_xiaomi_steps, verified = false)
            has("oppo", "oneplus", "realme") ->
                Info("OPPO / OnePlus / realme", R.string.native_oppo, R.string.native_oppo_steps, verified = false)
            has("samsung") ->
                Info("Samsung (One UI)", R.string.native_samsung, R.string.native_samsung_steps, verified = false)
            has("huawei") ->
                Info("HUAWEI (HarmonyOS)", R.string.native_huawei, R.string.native_huawei_steps, verified = false)
            has("infinix", "tecno", "itel") ->
                Info("Infinix / TECNO", R.string.native_transsion, R.string.native_transsion_steps, verified = false)
            else -> null
        }
    }

    /** Opens the system notification settings (where these switches usually live), else Settings. */
    fun openSettings(context: Context) {
        val candidates = listOf(
            Intent("android.settings.NOTIFICATION_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                DebugLog.log("Native", "settings intent failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
