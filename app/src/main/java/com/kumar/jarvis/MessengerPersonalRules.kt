package com.kumar.jarvis

import org.json.JSONObject

internal fun messageExpiry(message: JSONObject): Double =
    maxOf(message.optDouble("expires", 0.0), message.optDouble("expires_at", 0.0))

internal fun locallyVisibleMessage(message: JSONObject, now: Double): Boolean {
    val expiry = messageExpiry(message)
    return !message.optBoolean("deleted") && message.optString("id").isNotBlank() &&
        (expiry <= 0.0 || expiry > now)
}

internal fun canBookmark(message: JSONObject): Boolean =
    locallyVisibleMessage(message, System.currentTimeMillis() / 1000.0) &&
        messageExpiry(message) <= 0.0 && message.optInt("ttl", 0) <= 0 &&
        message.optString("type") != "call"
