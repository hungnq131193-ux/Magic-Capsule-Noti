package com.horigin.app

import android.app.Application
import com.horigin.app.core.AppSettings

class HOriginApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppSettings.init(this)
    }
}
