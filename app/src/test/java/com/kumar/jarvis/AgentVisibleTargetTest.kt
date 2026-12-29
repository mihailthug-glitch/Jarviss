package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test

class AgentVisibleTargetTest {
    private val a="@ui:0000000000000001"
    private val b="@ui:0000000000000002"
    private val c="@ui:0000000000000003"

    @Test fun resolvesExactNameWithFormattingAndPresenceButNoFuzzySubstring() {
        val rows=listOf(AgentVisibleTarget.Candidate(a, "Тестовый Контакт\nв сети"), AgentVisibleTarget.Candidate(b,"Другой"))
        assertEquals(a,AgentVisibleTarget.resolve("Тестовый Контакт, в сети",rows).ref)
        assertEquals(a,AgentVisibleTarget.resolve("Тестовый Контакт",rows).ref)
        assertNull(AgentVisibleTarget.resolve("Контакт",rows).ref)
        assertEquals(a,AgentVisibleTarget.resolve("Фёдор",listOf(AgentVisibleTarget.Candidate(a,"Федор"))).ref)
    }

    @Test fun presenceFallbackDoesNotChooseBetweenTwoNames() {
        val rows=listOf(AgentVisibleTarget.Candidate(a,"Тест, в сети"),AgentVisibleTarget.Candidate(b,"Тест, не в сети"))
        val result=AgentVisibleTarget.resolve("Тест",rows)
        assertNull(result.ref)
        assertTrue(result.ambiguous)
        assertEquals(b,AgentVisibleTarget.resolve(b,rows).ref)
    }

    @Test fun stableReferenceSurvivesOnlyUnrelatedChanges() {
        val before="Приложение: org.example\n$a [текст] Контакт\n$b [текст] 12:00"
        val after="Приложение: org.example\n$a [текст] Контакт\n$b [текст] 12:01"
        assertTrue(AgentVisibleTarget.stillVisible(a,before,after))
        assertFalse(AgentVisibleTarget.stillVisible(a,before,after.replace(a,c)))
        assertFalse(AgentVisibleTarget.stillVisible(a,before,after.replace("org.example","other.app")))
        assertFalse(AgentVisibleTarget.stillVisible(a,before,after.replace("[текст] Контакт","[недоступно] Контакт")))
    }
    @Test fun relayoutRebindsOnlyUniqueCompleteObservedLabel() {
        val before="Приложение: org.example\n$a [текст] Контакт\n$b [текст] Другой"
        val after="Приложение: org.example\n$c [текст] Контакт\n$b [текст] Другой"
        assertEquals(c, AgentVisibleTarget.rebind(a,before,after))
        assertNull(AgentVisibleTarget.rebind(a,before,after.replace("Контакт","Другой")))
        assertNull(AgentVisibleTarget.rebind(a,before,after+"\n$a [текст] Контакт"))
        assertNull(AgentVisibleTarget.rebind(a,before,after.replace("org.example","other.app")))
        assertNull(AgentVisibleTarget.rebind(a,before.replace("Другой","Контакт"),after))
        assertNull(AgentVisibleTarget.rebind(a,before.replace("Контакт","x".repeat(90)),after.replace("Контакт","x".repeat(90))))
    }
}
