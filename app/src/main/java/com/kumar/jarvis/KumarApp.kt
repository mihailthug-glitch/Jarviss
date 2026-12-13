package com.kumar.jarvis

import android.app.Application
import android.content.pm.ApplicationInfo

/** Loads the theme before any activity or service builds UI. */
class KumarApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Bus.debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        KumarTheme.load(this)
    }
}
