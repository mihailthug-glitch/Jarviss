package com.kumar.jarvis

import org.json.JSONObject

/** Plaintext envelope encrypted as one unit for direct-message E2EE. */
internal object E2eePayload {
    fun encode(type: String, text: String, media: JSONObject?): String {
        val payload = JSONObject()
            .put("t", type)
            .put("text", text)
        media?.let { payload.put("media", JSONObject(it.toString())) }
        return payload.toString()
    }

    fun decode(plaintext: String): JSONObject? = try {
        JSONObject(plaintext).takeIf { it.optString("t").isNotBlank() }
    } catch (_: Exception) {
        null
    }
}
