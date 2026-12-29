package com.kumar.jarvis

import android.os.SystemClock

internal object AgentGoalState {
    val session = AgentGoalSession { SystemClock.elapsedRealtime() }
}
