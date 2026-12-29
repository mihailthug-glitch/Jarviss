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

    @Test fun focusAndValueStateMakeRealProgressVisibleWithoutText() {
        val empty = AgentLoopGuard.fieldState(false, false)
        val focused = AgentLoopGuard.fieldState(true, false)
        val filled = AgentLoopGuard.fieldState(true, true)
        assertNotEquals(empty, focused)
        assertNotEquals(focused, filled)
        assertTrue(focused.contains("В ФОКУСЕ"))
        assertTrue(focused.contains("пустое"))
        assertTrue(filled.contains("заполнено"))
        assertTrue(filled.contains("текст скрыт"))
    }

    @Test fun duplicateClickReplansToInputWithoutExecutingAgain() {
        val screen = "Приложение: app.example\n@ui:abc " + AgentLoopGuard.fieldState(true, false)
        val hint = AgentLoopGuard.duplicateRecoveryHint("click", screen, false)
        assertTrue(hint.contains("НЕ выполнялось"))
        assertTrue(hint.contains("следующий шаг type"))
        val afterInput = AgentLoopGuard.duplicateRecoveryHint("type", screen, true)
        assertTrue(afterInput.contains("не вводи снова"))
    }
}
