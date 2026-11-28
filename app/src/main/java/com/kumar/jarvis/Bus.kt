package com.kumar.jarvis

import android.util.Log

object Bus {
    @Volatile var listener: ((String) -> Unit)? = null
    fun log(s: String) {
        Log.d("Kumar", s)
        listener?.invoke(s)
    }
}
