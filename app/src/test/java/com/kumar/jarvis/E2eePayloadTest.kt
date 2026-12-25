package com.kumar.jarvis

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
        val media = JSONObject()
            .put("mime", "image/jpeg")
            .put("data", "opaque-base64-data")
        val decoded = E2eePayload.decode(E2eePayload.encode("image", "", media))
        assertNotNull(decoded)
        assertEquals("image", decoded?.optString("t"))
        assertEquals("image/jpeg", decoded?.optJSONObject("media")?.optString("mime"))
        assertEquals("opaque-base64-data", decoded?.optJSONObject("media")?.optString("data"))
    }

    @Test
    fun rejectsMalformedOrUnversionedPayload() {
        assertNull(E2eePayload.decode("not json"))
        assertNull(E2eePayload.decode("{\"text\":\"missing type\"}"))
    }
}
