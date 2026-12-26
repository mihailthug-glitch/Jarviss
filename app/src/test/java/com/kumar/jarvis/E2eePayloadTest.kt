package com.kumar.jarvis

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class E2eePayloadTest {
    @Test
    fun roundTripsTextPayload() {
        val decoded = E2eePayload.decode(E2eePayload.encode("text", "Привет", null))
        assertNotNull(decoded)
        assertEquals("text", decoded?.optString("t"))
        assertEquals("Привет", decoded?.optString("text"))
    }

    @Test
    fun roundTripsMediaInsideEncryptedEnvelope() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01)
        val encodedBytes = Base64.getEncoder().encodeToString(jpeg)
        val media = JSONObject()
            .put("mime", "image/jpeg")
            .put("data", encodedBytes)
        val decoded = E2eePayload.decode(E2eePayload.encode("image", "", media))
        assertNotNull(decoded)
        assertEquals("image", decoded?.optString("t"))
        assertEquals("image/jpeg", decoded?.optJSONObject("media")?.optString("mime"))
        assertEquals(encodedBytes, decoded?.optJSONObject("media")?.optString("data"))
    }

    @Test
    fun forwardedMediaKeepsItsOriginAfterEncryptionPayloadDecode() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01)
        val media = JSONObject()
            .put("mime", "image/jpeg")
            .put("data", Base64.getEncoder().encodeToString(jpeg))
        val attribution = "↪ Переслано от Владислав:\nСмотри фото"
        val decoded = E2eePayload.decode(E2eePayload.encode("image", attribution, media))
        assertNotNull(decoded)
        assertEquals(attribution, decoded?.optString("text"))
        assertEquals("image/jpeg", decoded?.optJSONObject("media")?.optString("mime"))
    }

    @Test
    fun acceptsValidPdfAttachment() {
        val bytes = "%PDF-1.7".toByteArray(Charsets.US_ASCII)
        val media = JSONObject()
            .put("mime", "application/pdf")
            .put("data", Base64.getEncoder().encodeToString(bytes))
            .put("name", "document.pdf")
        val decoded = E2eePayload.decode(E2eePayload.encode("file", "", media))
        assertNotNull(decoded)
        assertEquals("application/pdf", decoded?.optJSONObject("media")?.optString("mime"))
    }

    @Test
    fun rejectsMalformedOrUnversionedPayload() {
        assertNull(E2eePayload.decode("not json"))
        assertNull(E2eePayload.decode("{\"text\":\"missing type\"}"))
        assertNull(E2eePayload.decode("{\"t\":\"unknown\",\"text\":\"hello\"}"))
    }

    @Test
    fun rejectsOversizedTextAndUnexpectedMedia() {
        assertNull(E2eePayload.decode(E2eePayload.encode("text", "x".repeat(4_001), null)))
        val unexpected = JSONObject().put("mime", "image/jpeg").put("data", "AA==")
        assertNull(E2eePayload.decode(E2eePayload.encode("text", "hello", unexpected)))
    }

    @Test
    fun rejectsInvalidMimeMagicAndOversizedMedia() {
        val invalidImage = JSONObject().put("mime", "image/jpeg").put("data", "AA==")
        assertNull(E2eePayload.decode(E2eePayload.encode("image", "", invalidImage)))

        val unapproved = JSONObject()
            .put("mime", "application/x-msdownload")
            .put("data", "TVqQ")
        assertNull(E2eePayload.decode(E2eePayload.encode("file", "", unapproved)))

        val oversized = JSONObject()
            .put("mime", "audio/mp4")
            .put("data", "A".repeat(640_001))
        assertNull(E2eePayload.decode(E2eePayload.encode("voice", "", oversized)))
    }

    @Test
    fun rejectsInvalidLocationCoordinates() {
        assertNull(E2eePayload.decode(E2eePayload.encode("location", "999,181", null)))
        assertNotNull(E2eePayload.decode(E2eePayload.encode("location", "51.12345,17.12345", null)))
    }
}
