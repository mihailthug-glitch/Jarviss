package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test

class MessengerDraftShelfTest {
    @Test fun draftsAreChatAndAccountScoped() {
        val shelf = MessengerDraftShelf()
        shelf.bind("a")
        shelf.save("a", "one", "first")
        shelf.save("a", "two", "second")
        assertEquals("first", shelf.text("a", "one"))
        assertEquals("second", shelf.text("a", "two"))
        assertEquals("", shelf.text("b", "one"))
        shelf.bind("b")
        shelf.fail("a", "one", "late failure")
        assertFalse(shelf.hasWork("b", "one"))
        shelf.bind("a")
        assertFalse(shelf.hasWork("a", "one"))
    }

    @Test fun failedSendDoesNotOverwriteNewDraft() {
        val shelf = MessengerDraftShelf()
        shelf.bind("a")
        shelf.save("a", "chat", "new")
        shelf.fail("a", "chat", "old")
        assertEquals("new", shelf.text("a", "chat"))
        assertEquals(listOf("old"), shelf.failures("a", "chat"))
        assertNull(shelf.recover("a", "chat"))
        shelf.save("a", "chat", "")
        assertEquals("old", shelf.recover("a", "chat"))
        assertEquals("old", shelf.text("a", "chat"))
        assertTrue(shelf.failures("a", "chat").isEmpty())
    }

    @Test fun failedSendRestoresEmptyDraftAndCacheIsBounded() {
        val shelf = MessengerDraftShelf(maxChats = 2, maxFailedPerChat = 2)
        shelf.bind("a")
        shelf.fail("a", "one", "retry")
        assertEquals("retry", shelf.text("a", "one"))
        shelf.fail("a", "one", "first")
        shelf.fail("a", "one", "second")
        shelf.fail("a", "one", "third")
        assertEquals(listOf("second", "third"), shelf.failures("a", "one"))
        shelf.save("a", "two", "2")
        shelf.save("a", "three", "3")
        assertFalse(shelf.hasWork("a", "one"))
        shelf.save("", "three", "leak")
        assertEquals("3", shelf.text("a", "three"))
    }

    @Test fun inboxPriorityKeepsPinnedThenUnreadThenDrafts() {
        assertTrue(inboxPriority(true, 0, false, false) < inboxPriority(false, 3, true, true))
        assertTrue(inboxPriority(false, 3, false, false) < inboxPriority(false, 0, true, true))
        assertTrue(inboxPriority(false, 0, true, false) < inboxPriority(false, 0, false, true))
        assertTrue(inboxPriority(false, 0, false, true) < inboxPriority(false, 0, false, false))
    }
}
