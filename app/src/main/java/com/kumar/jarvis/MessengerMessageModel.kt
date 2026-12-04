package com.kumar.jarvis

import org.json.JSONObject

/**
 * Typed presentation metadata for a wire-format messenger message.
 *
 * Keeps the large view from repeatedly interpreting status, author, expiry,
 * and call outcome fields while leaving rendering and E2EE resolution in the UI.
 */
internal data class MessengerMessageModel(
    val mine: Boolean,
    val authorName: String,
    val type: String,
    val expiresAt: Double,
    val missedIncoming: Boolean
) {
    companion object {
        fun from(message: JSONObject): MessengerMessageModel {
            val mine = message.has("status") && !message.isNull("status")
            val authorName = message.optJSONObject("author")
                ?.optString("name")
                ?.takeIf { it.isNotBlank() }
                ?: "Участник"
            val type = message.optString("type", "text")
            val outcome = message.optJSONObject("call")?.optString("outcome")
            return MessengerMessageModel(
                mine = mine,
                authorName = authorName,
                type = type,
                expiresAt = message.optDouble("expires", 0.0),
                missedIncoming = type == "call" && !mine &&
                    outcome in setOf("missed", "cancelled")
            )
        }
    }
}
