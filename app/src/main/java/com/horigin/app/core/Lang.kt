package com.horigin.app.core

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import androidx.annotation.RequiresApi
import java.util.Locale

/**
 * Vietnamese or English. The system keeps the choice and hands it to every part of the app; texts are in `res/values`
 * (English) and `res/values-vi`. Below, only what plain code without a Context has to say.
 */
object Lang {
    val vietnamese: Boolean get() = Locale.getDefault().language == "vi"

    val locale: Locale get() = if (vietnamese) Locale.forLanguageTag("vi") else Locale.ENGLISH

    fun pick(vi: String, en: String): String = if (vietnamese) vi else en

    // ponytail: below Android 13 there is no choice per app, it follows the phone; AppCompat would add one.
    @RequiresApi(33)
    fun choose(context: Context, vietnamese: Boolean) {
        context.getSystemService(LocaleManager::class.java).applicationLocales =
            LocaleList.forLanguageTags(if (vietnamese) "vi" else "en")
    }
}
