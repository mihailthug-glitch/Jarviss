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
        val encodedBytes = Base64.getEncoder().encodeToString(
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x01)
        )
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
    fun rejectsInvalidOrOversizedEncryptedMediaPayload() {
        val invalidImage = JSONObject().put("mime", "image/jpeg").put("data", "AA==")
        assertNull(E2eePayload.decode(E2eePayload.encode("image", "", invalidImage)))

        val oversized = JSONObject()
            .put("mime", "audio/mp4")
            .put("data", "A".repeat(640_001))
        assertNull(E2eePayload.decode(E2eePayload.encode("voice", "", oversized)))
    }
}
