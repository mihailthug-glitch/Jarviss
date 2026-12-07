package com.kumar.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopGuardTest {
    @Test fun continuesOnlyWhenAllActionsSucceededUnlessRecovering() {
        assertTrue(AgentLoopGuard.shouldContinue(true, 2, 2, false))
        assertFalse(AgentLoopGuard.shouldContinue(true, 2, 1, false))
        assertTrue(AgentLoopGuard.shouldContinue(false, 2, 0, false, recoveryRequested = true))
    }

    @Test fun stopAlwaysWinsOverRecoveryRequest() {
        assertFalse(AgentLoopGuard.shouldContinue(false, 1, 0, true, recoveryRequested = true))
    }

    @Test fun doesNotContinueAfterEmptyActionBatch() {
        assertFalse(AgentLoopGuard.shouldContinue(true, 0, 0, false))
    }
}
