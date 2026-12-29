package com.kumar.jarvis
import org.junit.Assert.*
import org.junit.Test
class AgentPrivacyTest {
    @Test fun settingsAreNotMistakenForIngBank() {
        assertFalse(AgentPrivacy.isProtectedPackage("com.android.settings"))
        assertFalse(AgentPrivacy.isProtectedPackage("com.google.android.apps.messaging"))
        assertTrue(AgentPrivacy.isProtectedPackage("pl.ing.mojeing"))
        assertTrue(AgentPrivacy.isProtectedPackage("com.revolut.revolut"))
        assertTrue(AgentPrivacy.isProtectedPackage("com.bitwarden.mobile"))
    }
}
