package com.kumar.jarvis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class MessengerPersonalVaultTest {
    @Test fun encryptedEnvelopeRoundTripsAndBindsAccount() {
        val key = SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
        val plain = "приватный черновик".toByteArray(Charsets.UTF_8)
        val a = PersonalVaultCodec.seal(key, "account-a", plain)
        val b = PersonalVaultCodec.seal(key, "account-a", plain)
        assertFalse(a.contentEquals(b))
        assertArrayEquals(plain, PersonalVaultCodec.open(key, "account-a", a))
        assertTrue(runCatching { PersonalVaultCodec.open(key, "account-b", a) }.isFailure)
        val modified = a.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertTrue(runCatching { PersonalVaultCodec.open(key, "account-a", modified) }.isFailure)
        assertTrue(runCatching { PersonalVaultCodec.open(key, "account-a", a.copyOf(10)) }.isFailure)
    }

    @Test fun draftSerializationKeepsFailureQueueAndScopes() {
        val original = MessengerDraftShelf()
        original.bind("a")
        original.save("a", "chat", "new")
        original.fail("a", "chat", "old")
        val restored = MessengerDraftShelf()
        restored.bind("b")
        restored.restore("a", original.export("a"))
        assertFalse(restored.hasWork("b", "chat"))
        restored.bind("a")
        restored.restore("a", original.export("a"))
        assertEquals("new", restored.text("a", "chat"))
        assertEquals(listOf("old"), restored.failures("a", "chat"))
        assertEquals(0, original.export("b").length())
    }

    @Test fun bookmarkReferencesAreUniqueBoundedAndRoundTrip() {
        val marks = MessageMarkShelf(capacity = 2)
        assertTrue(marks.toggle(MessageMark("a", "one", 1.0)))
        assertTrue(marks.toggle(MessageMark("b", "one", 2.0)))
        assertTrue(marks.toggle(MessageMark("a", "two", 3.0)))
        assertFalse(marks.contains("a", "one"))
        val restored = MessageMarkShelf(capacity = 2)
        restored.restore(JSONArray(marks.export().toString()))
        assertEquals(listOf("two"), restored.list("a").map { it.messageId })
        assertTrue(restored.contains("b", "one"))
        assertFalse(restored.toggle(MessageMark("b", "one", 2.0)))
        assertFalse(restored.contains("b", "one"))
        assertFalse(marks.export().toString().contains("text"))
    }

    @Test fun deletedAndExpiredRecordsAreNeverSearchableOrBookmarked() {
        val msg = JSONObject().put("id", "m").put("text", "secret")
        assertTrue(locallyVisibleMessage(msg, 100.0))
        assertTrue(canBookmark(msg))
        msg.put("expires", 99.0)
        assertFalse(locallyVisibleMessage(msg, 100.0))
        msg.remove("expires")
        msg.put("expires_at", 99.0)
        assertFalse(locallyVisibleMessage(msg, 100.0))
        msg.remove("expires_at")
        msg.put("ttl", 60)
        assertFalse(canBookmark(msg))
        msg.put("deleted", true)
        assertFalse(locallyVisibleMessage(msg, 100.0))
    }
}
