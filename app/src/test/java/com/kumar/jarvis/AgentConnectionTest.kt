package com.kumar.jarvis

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentConnectionTest {
    @Test fun brokenStreamRetriesOnlyWhenTaskStillActive() {
        val lost = JSONObject().put("stream_error", true)
        assertTrue(AgentConnection.retryText(lost, false, 15000))
        assertFalse(AgentConnection.retryText(lost, false, 5000))
        assertFalse(AgentConnection.retryText(lost.put("cancelled", true), true, 15000))
    }

    @Test fun visionFailureMayFallBackButAuthAndRateLimitMayNot() {
        assertTrue(AgentConnection.retryText(AgentConnection.failure("model_unavailable", ""), true, 15000))
        assertFalse(AgentConnection.retryText(AgentConnection.failure("model_unavailable", ""), false, 15000))
        assertFalse(AgentConnection.retryText(AgentConnection.httpFailure(401), true, 15000))
        assertFalse(AgentConnection.retryText(AgentConnection.httpFailure(429), true, 15000))
    }

    @Test fun unverifiedActionStateIsNotReportedAsSuccess() {
        val error = AgentConnection.httpFailure(503)
        assertTrue(AgentConnection.failed(error))
        assertEquals(0, error.getJSONArray("actions").length())
        assertTrue(AgentConnection.message(error, true).contains("Проверь экран"))
        assertFalse(AgentConnection.message(error, false).contains("уже могли"))
    }

    @Test fun malformedFinalCannotBeAnExecutableDecision() {
        assertFalse(AgentConnection.validFinal(JSONObject().put("say", "готово")))
        assertTrue(AgentConnection.validFinal(JSONObject("""{"say":"готово","actions":[]}""")))
        assertTrue(AgentConnection.validFinal(AgentConnection.httpFailure(500)))
    }
}
