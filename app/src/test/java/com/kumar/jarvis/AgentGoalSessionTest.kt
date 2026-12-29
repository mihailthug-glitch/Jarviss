package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test

class AgentGoalSessionTest {
    private var time = 100L
    private val session = AgentGoalSession { time }
    private val scope = AgentGoalSession.Scope("qa", "https://example.test")
    private fun begin(text: String) = requireNotNull(session.begin(scope, text))

    @Test fun newContactReplacesPendingQuestionAndRepeatUsesLatestGoal() {
        val old = begin("Открой в Telegram чат с Альфой")
        session.openedApp(old.id, "Telegram")
        session.finish(old.id, "Какой контакт Альфа открыть: 18:59 или 15:17?")
        val fresh = begin("Открой в телеграмме чат с Бетой")
        assertEquals("Открой в телеграмме чат с Бетой", fresh.command)
        assertFalse(fresh.context.contains("Альф"))
        assertFalse(fresh.context.contains("18:59"))
        assertFalse(fresh.recall)
        assertTrue(fresh.context.contains("Telegram"))
        session.finish(fresh.id)
        val repeated = begin("Ещё раз!")
        assertEquals(fresh.original, repeated.command)
        assertFalse(repeated.context.contains("Альф"))
        val replacement = begin("Гамму открой")
        assertEquals("Гамму открой", replacement.command)
        assertFalse(replacement.context.contains("Бет"))
        assertFalse(replacement.context.contains("Альф"))
    }

    @Test fun explicitChoiceIsScopedToOnlyTheCurrentQuestion() {
        val goal = begin("Открой чат с Дельтой")
        session.finish(goal.id, "Какой контакт Дельта: первый или второй?")
        val choice = begin("второй")
        assertTrue(choice.command.startsWith(goal.original))
        assertTrue(choice.command.contains("Уточнение пользователя: второй"))
        assertTrue(choice.context.contains("Уточнение только к текущей цели: второй"))
        assertTrue(choice.context.contains("Дельта"))
        session.finish(choice.id)
        val independent = begin("Открой настройки")
        assertFalse(independent.context.contains("Дельта"))
    }

    @Test fun newTaskAndAccountScopeInvalidatePreviousCompletion() {
        val first = begin("Открой приложение А")
        val second = begin("Открой приложение Б")
        session.openedApp(first.id, "Старое приложение")
        session.finish(first.id, "Старый вопрос?")
        assertFalse(session.isCurrent(first.id))
        assertTrue(session.isCurrent(second.id))
        assertFalse(begin("еще раз").context.contains("Старое приложение"))
        assertNull(session.begin(AgentGoalSession.Scope("other", scope.server), "еще раз"))
        val third = begin("Открой приложение В")
        assertNull(session.begin(AgentGoalSession.Scope(scope.owner, "https://other.test"), "еще раз"))
        assertFalse(session.isCurrent(third.id))
    }

    @Test fun expirationCancellationAndUnsafeRepeatAreFailClosed() {
        val initial = begin("Поставь будильник")
        session.actionStarted(initial.id, "set_alarm")
        session.finish(initial.id)
        assertNull(session.begin(scope, "повтори"))
        begin("Открой поиск")
        time += 5 * 60_000L + 1
        assertNull(session.begin(scope, "ещё раз"))
        begin("Открой календарь")
        session.clear()
        assertNull(session.begin(scope, "ещё раз"))
    }

    @Test fun ordinaryPhoneCommandsDoNotRetrieveDurableMemory() {
        assertFalse(begin("Найди чат с человеком").recall)
        assertFalse(begin("Открой 20-й чат").recall)
        assertFalse(begin("Открой браузер и найди рецепт").recall)
        assertTrue(begin("Вспомни наш проект").recall)
        assertTrue(begin("Что ты обо мне знаешь?").recall)
        assertFalse(begin("Открой проект в браузере").recall)
    }
}
