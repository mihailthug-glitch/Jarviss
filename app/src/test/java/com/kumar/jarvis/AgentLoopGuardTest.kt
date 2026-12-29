package com.kumar.jarvis

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.json.JSONObject
import org.junit.Test

class AgentLoopGuardTest {
    @Test fun sameScrollCanContinueOnDifferentViewportButNotCycle() {
        val action = JSONObject().put("type", "scroll").put("dir", "down")
        val seen = hashSetOf<String>()
        assertTrue(seen.add(AgentLoopGuard.attemptKey(action, "list A")))
        assertTrue(seen.add(AgentLoopGuard.attemptKey(action, "list B")))
        assertFalse(seen.add(AgentLoopGuard.attemptKey(action, "list A")))
    }

    @Test fun sideEffectsRemainSingleShotAcrossViewports() {
        val action = JSONObject().put("type", "alarm").put("hour", 8).put("minute", 0)
        assertEquals(AgentLoopGuard.attemptKey(action, "A"), AgentLoopGuard.attemptKey(action, "B"))
    }

    @Test fun navigationUsesFreshObservation() {
        assertTrue(AgentLoopGuard.needsFreshScreen("open_app"))
        assertTrue(AgentLoopGuard.needsFreshScreen("click"))
        assertTrue(AgentLoopGuard.isScreenAction("scroll"))
        assertFalse(AgentLoopGuard.isScreenAction("alarm"))
    }

    @Test fun scrollWithoutContextCannotRepeat() {
        val action = JSONObject().put("type", "scroll").put("dir", "down")
        assertEquals(AgentLoopGuard.attemptKey(action, null), AgentLoopGuard.attemptKey(action, ""))
        assertNotEquals(AgentLoopGuard.attemptKey(action, "list A"), AgentLoopGuard.attemptKey(action, null))
    }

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
