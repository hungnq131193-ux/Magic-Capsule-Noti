package com.horigin.app.sources

import android.app.ActivityManager
import android.content.Context

object RamSource {
    /** Used and total RAM in bytes. */
    fun read(context: Context): Pair<Long, Long> {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return (info.totalMem - info.availMem) to info.totalMem
    }
}
