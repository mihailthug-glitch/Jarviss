package com.kumar.jarvis

import org.json.JSONObject
import java.util.Base64

/** Plaintext envelope encrypted as one unit for direct-message E2EE. */
internal object E2eePayload {
    private const val MAX_TEXT_CHARS = 4_000
    private const val MAX_MEDIA_BASE64_CHARS = 640_000
    private const val MAX_MEDIA_BYTES = 450_000

    private val imageMimes = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
    private val voiceMimes = setOf("audio/webm", "audio/ogg", "audio/mpeg", "audio/mp4", "audio/wav", "audio/x-wav")
    private val fileMimes = setOf(
        "application/pdf",
        "text/plain",
        "application/zip",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    )
    private val videoMimes = setOf("video/mp4", "video/webm", "video/3gpp")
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
     * The server cannot inspect E2EE media, so the receiving client mirrors its
     * MIME allowlist, decoded byte limits and magic-byte checks.
     */
    fun decode(plaintext: String): JSONObject? {
        return try {
            val payload = JSONObject(plaintext)
            if (payload.opt("t") !is String) return null
            val type = payload.optString("t").lowercase()
            if (type !in supportedTypes) return null

            val textValue = payload.opt("text")
            if (textValue != null && textValue !is String) return null
            val text = cleanText(textValue as? String ?: "")
            if (text.length > MAX_TEXT_CHARS) return null

            val mediaValue = payload.opt("media")
            if (mediaValue != null && mediaValue !is JSONObject) return null
            val media = mediaValue as? JSONObject
            if (type in setOf("image", "file", "voice")) {
                if (media == null) return null
                val mime = media.optString("mime").trim().lowercase()
                val encoded = media.optString("data")
                if (mime.isBlank() || mime.length > 80 ||
                    encoded.isBlank() || encoded.length > MAX_MEDIA_BASE64_CHARS
                ) return null

                val byteLimit = when (type) {
                    "image" -> {
                        if (mime !in imageMimes) return null
                        150_000
                    }
                    "voice" -> {
                        if (mime !in voiceMimes) return null
                        400_000
                    }
                    else -> when {
                        mime in videoMimes -> 450_000
                        mime in fileMimes -> 400_000
                        else -> return null
                    }
                }

                val bytes = Base64.getDecoder().decode(encoded)
                if (bytes.isEmpty() || bytes.size > minOf(byteLimit, MAX_MEDIA_BYTES)) return null
                if (!hasValidMagic(mime, bytes)) return null

                val durationValue = media.opt("duration")
                if (durationValue != null && durationValue !is Number) return null
                val duration = media.optInt("duration", 0)
                if (duration !in 0..600) return null
                val name = cleanText(media.optString("name", ""))
                if (name.length > 80) return null
                media.put("mime", mime).put("name", name)
            } else if (media != null) {
                return null
            }

            if (type == "location" && !isValidLocation(text)) return null
            payload.put("t", type).put("text", text)
            payload
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanText(value: String): String = buildString(value.length) {
        for (char in value) {
            val code = char.code
            val control = code in 0x00..0x08 || code in 0x0B..0x0C ||
                code in 0x0E..0x1F || code == 0x7F ||
                code in 0x200E..0x200F || code in 0x202A..0x202E ||
                code in 0x2066..0x2069
            if (!control) append(char)
        }
    }

    private fun isValidLocation(value: String): Boolean {
        val parts = value.split(",", limit = 2)
        if (parts.size != 2) return false
        val latitude = parts[0].toDoubleOrNull() ?: return false
        val longitude = parts[1].toDoubleOrNull() ?: return false
        return latitude in -90.0..90.0 && longitude in -180.0..180.0
    }

    private fun hasValidMagic(mime: String, bytes: ByteArray): Boolean = when (mime) {
        "image/jpeg" -> bytes.startsWithBytes(0xFF, 0xD8, 0xFF)
        "image/png" -> bytes.startsWithBytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        "image/gif" -> bytes.startsWithAscii("GIF87a") || bytes.startsWithAscii("GIF89a")
        "image/webp" -> bytes.hasAsciiAt(0, "RIFF") && bytes.hasAsciiAt(8, "WEBP")
        "video/mp4", "video/3gpp" -> bytes.hasAsciiAt(4, "ftyp")
        "video/webm", "audio/webm" -> bytes.startsWithBytes(0x1A, 0x45, 0xDF, 0xA3)
        "application/pdf" -> bytes.startsWithAscii("%PDF")
        "application/zip",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> bytes.startsWithAscii("PK")
        "application/msword", "application/vnd.ms-excel" ->
            bytes.startsWithBytes(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1) ||
                bytes.startsWithAscii("PK")
        "audio/ogg" -> bytes.startsWithAscii("OggS")
        "audio/wav", "audio/x-wav" -> bytes.hasAsciiAt(0, "RIFF") && bytes.hasAsciiAt(8, "WAVE")
        else -> true
    }

    private fun ByteArray.startsWithAscii(value: String): Boolean =
        startsWithBytes(*value.map { it.code }.toIntArray())

    private fun ByteArray.hasAsciiAt(offset: Int, value: String): Boolean =
        size >= offset + value.length && value.indices.all { this[offset + it].toInt().toChar() == value[it] }

    private fun ByteArray.startsWithBytes(vararg expected: Int): Boolean =
        size >= expected.size && expected.indices.all { (this[it].toInt() and 0xFF) == expected[it] }
}
