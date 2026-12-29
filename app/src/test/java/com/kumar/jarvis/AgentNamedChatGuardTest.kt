package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test

class AgentNamedChatGuardTest {
    @Test fun previousContactCannotBecomeCurrentSearchOrResult() {
        val guard = requireNotNull(AgentNamedChatGuard.fromGoal("Открой в телеграмме чат с Мистером Максом"))
        assertTrue(guard.acceptsQuery("Мистер Макс"))
        assertTrue(guard.acceptsQuery("Mister Maks"))
        assertTrue(guard.acceptsQuery("Макс"))
        assertFalse(guard.acceptsQuery("Старый Контакт"))
        assertTrue(guard.acceptsResult("Мистер Макс, в сети"))
        assertFalse(guard.acceptsResult("Мистер Максим, в сети"))
        assertFalse(guard.acceptsResult("Старый Контакт, Мистер Макс"))
        assertFalse(guard.acceptsResult("Макс"))
        assertTrue(guard.mentionsTarget("Какой чат Мистер Макс открыть?"))
        assertFalse(guard.mentionsTarget("Какой контакт Старый Контакт открыть?"))
        assertTrue(guard.isNavigation("Поиск"))
    }

    @Test fun genericGoalsAreNotRewrittenAsNamedChat() {
        for (text in listOf("Открой двадцатый чат", "Открой чат с последним сообщением", "Открой настройки", "Открой приложение и прокрути вниз")) {
            assertNull(text, AgentNamedChatGuard.fromGoal(text))
        }
        val guard = requireNotNull(AgentNamedChatGuard.fromGoal("Открой чат с Прошивником!"))
        assertTrue(guard.acceptsResult("Прошивник"))
        val compound = requireNotNull(AgentNamedChatGuard.fromGoal("Открой чат с Анной и напиши привет"))
        assertTrue(compound.acceptsResult("Анна"))
    }

    @Test fun searchContextNeverUsesHiddenInputValue() {
        assertTrue(AgentNamedChatGuard.isSearchScreen("Приложение: example\n@ui:0000000000000001 [поле ввода, текст скрыт; В ФОКУСЕ; заполнено] Поиск"))
        assertFalse(AgentNamedChatGuard.isSearchScreen("Приложение: example\n@ui:0000000000000001 [поле ввода, текст скрыт; В ФОКУСЕ; заполнено] Сообщение"))
    }
    @Test fun changingGoalWithOldSearchRequiresNewResultAndRealChat() {
        val session = AgentGoalSession { 100L }
        val scope = AgentGoalSession.Scope("qa", "https://example.test")
        val old = requireNotNull(session.begin(scope,"Открой чат с Первым Другом"))
        session.openedApp(old.id,"Telegram")
        session.finish(old.id,"Какой контакт Первый Друг открыть?")
        val next = requireNotNull(session.begin(scope,"Мистера Макса открой"))
        val guard = requireNotNull(AgentNamedChatGuard.fromGoal(next.original,next.previousApp))
        val first="@ui:0000000000000001"
        val second="@ui:0000000000000002"
        val third="@ui:0000000000000003"
        val stale="Приложение: org.telegram.messenger\n$first [поле ввода, текст скрыт; В ФОКУСЕ; заполнено] Поиск\n$second [текст] Первый Друг"
        assertFalse(guard.acceptsResult("Первый Друг"))
        assertFalse(guard.acceptsQuery("Первого Друга"))
        assertFalse(guard.screenConfirmsChat(stale))
        assertTrue(guard.acceptsQuery("Мистер Макс"))
        val results=stale.replace("Первый Друг","Мистер Макс")
        assertFalse(guard.screenConfirmsChat(results))
        assertEquals(third,AgentVisibleTarget.rebind(second,results,results.replace(second,third)))
        val opened="Приложение: org.telegram.messenger\n$third [текст] Мистер Макс\n$first [поле ввода, текст скрыт; без фокуса; пустое] Сообщение"
        assertTrue(guard.screenConfirmsChat(opened))
        assertTrue(guard.shouldFinish(opened))
        assertFalse(guard.shouldFinish(results))
        val draft = requireNotNull(AgentNamedChatGuard.fromGoal("Открой чат с Мистером Максом и напиши привет"))
        assertTrue(draft.screenConfirmsChat(opened))
        assertFalse(draft.shouldFinish(opened))
        session.finish(next.id)
        assertEquals(next.command,session.begin(scope,"Ещё раз")?.command)
    }
}
