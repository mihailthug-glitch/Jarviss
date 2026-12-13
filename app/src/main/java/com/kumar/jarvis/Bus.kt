package com.kumar.jarvis

import android.util.Log

object Bus {
    @Volatile var listener: ((String) -> Unit)? = null
    /** Messages contain recognized speech and replies, so they reach Logcat only in debug builds. */
    @Volatile var debuggable = false
    fun log(s: String) {
        if (debuggable) Log.d("Kumar", s)
        listener?.invoke(s)
    }
}
