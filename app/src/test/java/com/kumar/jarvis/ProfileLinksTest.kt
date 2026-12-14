package com.kumar.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileLinksTest {
    @Test fun parsesTelegramAndAppAccounts() {
        assertEquals(123456789L, ProfileLinks.parse("kumar://id/k123456789"))
        assertEquals(-5L, ProfileLinks.parse("kumar://id/k-5"))
        assertEquals(-5L, ProfileLinks.parse(ProfileLinks.link("k-5")))
    }

    @Test fun rejectsForeignOrBrokenLinks() {
        assertNull(ProfileLinks.parse(null))
        assertNull(ProfileLinks.parse("https://id/k5"))
        assertNull(ProfileLinks.parse("kumar://id/k0"))
        assertNull(ProfileLinks.parse("kumar://id/5"))
        assertNull(ProfileLinks.parse("kumar://id/k5?x=1"))
        assertNull(ProfileLinks.parse("kumar://id/k99999999999999999999"))
    }
}
