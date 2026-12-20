package com.horigin.app

import android.app.Application
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog

class HOriginApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        AppSettings.init(this)
    }
}
