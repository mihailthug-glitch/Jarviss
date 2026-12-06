package com.kumar.jarvis

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MemoryDocumentTest {
    @Test
    fun missingSectionsAreInitializedWithoutDroppingOtherFields() {
        val parsed = Memory.parseDocument("""{"schema":1,"facts":["remember this"]}""")

        assertEquals(1, parsed.getInt("schema"))
        assertEquals("remember this", parsed.getJSONArray("facts").getString(0))
        listOf("turns", "projects", "episodes", "knowledge", "tasks").forEach {
            assertEquals(0, parsed.getJSONArray(it).length())
        }
    }

    @Test
    fun acceptsACompleteWellFormedMemoryDocument() {
        val raw = JSONObject()
            .put("facts", JSONArray().put("Jarviss is the assistant"))
            .put("turns", JSONArray().put(JSONArray().put("hello").put("hi")))
            .put("projects", JSONArray().put(JSONObject().put("name", "Kumar")))
            .put("episodes", JSONArray().put(JSONObject().put("title", "Release")))
            .put("knowledge", JSONArray().put(JSONObject().put("topic", "Memory")))
            .put("tasks", JSONArray().put(JSONObject().put("task", "Test")))
            .toString()

        val parsed = Memory.parseDocument(raw)

        assertEquals("Kumar", parsed.getJSONArray("projects").getJSONObject(0).getString("name"))
        assertEquals("Release", parsed.getJSONArray("episodes").getJSONObject(0).getString("title"))
        assertEquals("Memory", parsed.getJSONArray("knowledge").getJSONObject(0).getString("topic"))
        assertEquals("Test", parsed.getJSONArray("tasks").getJSONObject(0).getString("task"))
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsNonStringFactsInsteadOfSilentlyDroppingThem() {
        Memory.parseDocument("""{"facts":["valid",42]}""")
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsMalformedConversationTurns() {
        Memory.parseDocument("""{"turns":[["question"]]}""")
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsNonObjectStructuredRecords() {
        Memory.parseDocument("""{"projects":[{"name":"Kumar"},"broken"]}""")
    }

    @Test
    fun normalizesPunctuationCaseAndRussianYoConsistently() {
        assertEquals("елка kumar 2026", Memory.normalizeMemoryText("ЁЛКА, Kumar! 2026"))
        assertEquals(
            Memory.normalizeMemoryText("Кумар, запомни!"),
            Memory.normalizeMemoryText("кумар запомни")
        )
    }

    @Test
    fun rejectsEveryMalformedSectionType() {
        listOf("facts", "turns", "projects", "episodes", "knowledge", "tasks").forEach { key ->
            assertThrows(IllegalStateException::class.java) {
                Memory.parseDocument(JSONObject().put(key, "not-an-array").toString())
            }
        }
    }

    @Test
    fun rejectsTurnRowsThatAreNotArrays() {
        assertThrows(IllegalStateException::class.java) {
            Memory.parseDocument("""{"turns":[{"user":"hello"}]}""")
        }
    }

    @Test
    fun preservesUnknownForwardCompatibleFields() {
        val parsed = Memory.parseDocument("""{"schema":2,"custom":{"enabled":true}}""")
        assertEquals(2, parsed.getInt("schema"))
        assertEquals(true, parsed.getJSONObject("custom").getBoolean("enabled"))
    }

    @Test
    fun rejectsWrongTypesInKnownRecordFields() {
        assertThrows(IllegalStateException::class.java) {
            Memory.parseDocument("""{"projects":[{"name":42}]}""")
        }
        assertThrows(IllegalStateException::class.java) {
            Memory.parseDocument("""{"tasks":[{"task":"backup","updated_at":"yesterday"}]}""")
        }
    }

    @Test
    fun agentLoopRecognizesFailuresEvenWithExplanatoryPrefixes() {
        listOf(
            "Готово, но действие не выполнено: Android запретил его",
            "Ошибка open_app: приложение не установлено",
            "Сначала включи специальные возможности"
        ).forEach { assertEquals(true, AgentLoopGuard.isActionFailure(it)) }
    }

    @Test
    fun agentLoopDoesNotTreatSuccessfulActionsAsFailures() {
        listOf(
            "открыто: Telegram",
            "громкость 40%",
            "таймер запущен",
            "сообщение подготовлено. Нажми отправить вручную."
        ).forEach { assertEquals(false, AgentLoopGuard.isActionFailure(it)) }
    }

    @Test
    fun duplicateActionKeyIgnoresJsonPropertyOrder() {
        val first = JSONObject().put("type", "volume").put("percent", 40)
        val reordered = JSONObject().put("percent", 40).put("type", "volume")
        assertEquals(AgentLoopGuard.actionKey(first), AgentLoopGuard.actionKey(reordered))
    }

    @Test
    fun duplicateActionKeyStillDistinguishesDifferentArguments() {
        val first = JSONObject().put("type", "volume").put("percent", 40)
        val second = JSONObject().put("type", "volume").put("percent", 60)
        assertEquals(false, AgentLoopGuard.actionKey(first) == AgentLoopGuard.actionKey(second))
    }

    @Test
    fun agentLoopNeverContinuesWithoutACompletedActionBatch() {
        assertEquals(false, AgentLoopGuard.shouldContinue(true, 0, 0, false))
        assertEquals(false, AgentLoopGuard.shouldContinue(true, 2, 0, false))
        assertEquals(false, AgentLoopGuard.shouldContinue(true, 2, 1, false))
        assertEquals(false, AgentLoopGuard.shouldContinue(true, 2, 2, true))
        assertEquals(false, AgentLoopGuard.shouldContinue(false, 2, 2, false))
        assertEquals(true, AgentLoopGuard.shouldContinue(true, 2, 2, false))
    }

    @Test
    fun protectedWindowsBlockAutomatedInteractions() {
        assertEquals(true, AgentLoopGuard.shouldBlockProtectedInteraction(true))
        assertEquals(false, AgentLoopGuard.shouldBlockProtectedInteraction(false))
    }

    @Test
    fun agentLoopReportsOnlySanitizedScreenChangeEvidence() {
        assertEquals("проверка экрана недоступна", AgentLoopGuard.screenObservation(null, "screen"))
        assertEquals("проверка экрана недоступна", AgentLoopGuard.screenObservation("", "screen"))
        assertEquals("снимок экрана пока не изменился", AgentLoopGuard.screenObservation("tree A", "tree A"))
        assertEquals("снимок экрана изменился", AgentLoopGuard.screenObservation("tree A", "tree B"))
    }

    @Test(expected = org.json.JSONException::class)
    fun rejectsMalformedJson() {
        Memory.parseDocument("""{"facts":[}""")
    }
}
