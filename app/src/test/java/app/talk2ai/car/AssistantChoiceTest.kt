package app.talk2ai.car

import app.talk2ai.assistant.Provider
import org.junit.Assert.*
import org.junit.Test

class AssistantChoiceTest {
    @Test fun configuredProvidersComeFirstAndShowTheDefault() {
        val choices = assistantChoices(Provider.GEMINI, setOf(Provider.GEMINI, Provider.CHATGPT)) { "Voice mode" }
        assertEquals(Provider.entries.toSet(), choices.map { it.provider }.toSet())
        assertEquals(listOf(Provider.CHATGPT, Provider.GEMINI), choices.take(2).map { it.provider })
        assertEquals("Default · Voice mode", choices.single { it.current }.detail)
        assertTrue(choices.drop(2).all { it.detail == "Set up on phone" })
    }

    @Test fun credentialsAreRequiredEvenWhenTheDefaultHasNoKey() {
        val choices = assistantChoices(Provider.CLAUDE, emptySet()) { "Unavailable" }
        assertTrue(choices.none { it.configured })
        assertTrue(choices.all { it.detail == "Set up on phone" })
    }

    @Test fun aSavedAssistantIsIndependentOfTheNamedWakeOverride() {
        for (provider in Provider.entries) {
            val choices = assistantChoices(provider, Provider.entries.toSet()) { "Voice" }
            assertEquals(provider, choices.single { it.current }.provider)
        }
    }
}
