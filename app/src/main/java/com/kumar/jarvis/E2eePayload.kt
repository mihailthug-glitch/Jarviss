package com.kumar.jarvis

import org.json.JSONObject
import java.util.Base64

/** Plaintext envelope encrypted as one unit for direct-message E2EE. */
internal object E2eePayload {
    private const val MAX_TEXT_CHARS = 4_000
    private const val MAX_MEDIA_BASE64_CHARS = 640_000
    private const val MAX_MEDIA_BYTES = 480_000
    private val supportedTypes = setOf("text", "image", "file", "voice", "location")

    fun encode(type: String, text: String, media: JSONObject?): String {
        val payload = JSONObject()
            .put("t", type)
            .put("text", text)
        media?.let { payload.put("media", JSONObject(it.toString())) }
        return payload.toString()
    }

    /**
     * Validate the decrypted envelope before passing it to legacy message renderers.
     * The server cannot inspect E2EE media, so the receiving client enforces the same
     * type/size boundary before Base64 decoding or handing bytes to image/audio players.
     */
    fun decode(plaintext: String): JSONObject? {
        return try {
            val payload = JSONObject(plaintext)
        val type = payload.optString("t").lowercase()
        if (type !in supportedTypes) return null

        val text = payload.optString("text", "")
        if (text.length > MAX_TEXT_CHARS) return null

        val media = payload.optJSONObject("media")
        if (type in setOf("image", "file", "voice")) {
            if (media == null) return null
            val mime = media.optString("mime").trim().lowercase()
            val encoded = media.optString("data")
            if (mime.isBlank() || mime.length > 128 ||
                encoded.isBlank() || encoded.length > MAX_MEDIA_BASE64_CHARS
            ) return null
            when (type) {
                "image" -> if (mime != "image/jpeg") return null
                "voice" -> if (!mime.startsWith("audio/")) return null
                "file" -> Unit
            }
            val bytes = Base64.getDecoder().decode(encoded)
            if (bytes.isEmpty() || bytes.size > MAX_MEDIA_BYTES) return null
            if (type == "image" && !hasJpegSignature(bytes)) return null

            val duration = media.optInt("duration", 0)
            if (duration !in 0..3_600) return null
            val name = media.optString("name", "")
            if (name.length > 80) return null
        } else if (media != null) {
            return null
        }
            payload
        } catch (_: Exception) {
            null
        }
    }

    private fun hasJpegSignature(bytes: ByteArray): Boolean =
        bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
}
