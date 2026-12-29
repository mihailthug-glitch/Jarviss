package com.kumar.jarvis
import org.junit.Assert.*
import org.junit.Test
class AgentSkillModelTest {
    @Test fun exactGoalOnly() {
        val s=AgentSkill("Открой настройки Wi-Fi", listOf("Открыть Settings"))
        assertEquals(s, AgentSkillModel.match(listOf(s), "НАВЫК: открой настройки wi-fi"))
        assertNull(AgentSkillModel.match(listOf(s), "Открой настройки Wi-Fi и удали сеть"))
        assertEquals(listOf(s),AgentSkillModel.decode(AgentSkillModel.encode(listOf(s))))
    }
    @Test fun labelsRejectSecretsAndDangerousActions() {
        assertNull(AgentSkillModel.safeLabel("Password"))
        assertNull(AgentSkillModel.safeLabel("123456"))
        assertNull(AgentSkillModel.safeLabel("Отправить"))
        assertEquals("Wi-Fi",AgentSkillModel.safeLabel("Wi-Fi\nДругие сведения"))
    }
    @Test fun boundedDeduplicatedDemonstration() {
        var s=emptyList<String>()
        repeat(30){s=AgentSkillModel.append(s,"Шаг $it")}
        assertEquals(12,s.size)
        assertEquals(listOf("Назад"),AgentSkillModel.append(listOf("Назад"),"Назад"))
    }
}
