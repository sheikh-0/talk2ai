package app.talk2ai.assistant

import app.talk2ai.settings.SpeechLanguage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AssistantToolsTest {
    private fun args(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    @Test
    fun `tool calls become actions`() {
        assertEquals(AssistantAction.Navigate("Rua Augusta 100, Lisboa"), AssistantTools.action("navigate", args("destination" to " Rua Augusta 100, Lisboa ")))
        assertEquals(AssistantAction.PlayMusic("Queen"), AssistantTools.action("play_music", args("query" to "Queen")))
        assertEquals(AssistantAction.SetLanguage(SpeechLanguage.PORTUGUESE), AssistantTools.action("set_language", args("language" to "pt-PT")))
    }

    @Test
    fun `unknown tools, missing arguments and unknown languages are ignored`() {
        assertNull(AssistantTools.action("call_mom", args("who" to "mom")))
        assertNull(AssistantTools.action("navigate", args("query" to "Lisboa")))
        assertNull(AssistantTools.action("navigate", args("destination" to "  ")))
        assertNull(AssistantTools.action("navigate", null))
        assertNull(AssistantTools.action("set_language", args("language" to "xx-XX")))
    }

    @Test
    fun `the schema has one required string, and the language list`() {
        val schema = AssistantTools.schema(AssistantTools.ALL.first { it.name == "set_language" }).toString()
        assertTrue(""""required":["language"]""" in schema)
        assertTrue(""""additionalProperties":false""" in schema)
        assertTrue(""""ru-RU"""" in schema && """"pt-PT"""" in schema)
    }

    @Test
    fun `a silent tool call is named aloud`() {
        assertEquals("Русский", AssistantTools.spokenFallback(AssistantAction.SetLanguage(SpeechLanguage.RUSSIAN)))
        assertEquals(Reply.Done("Rua Augusta 100", actions = listOf(AssistantAction.Navigate("Rua Augusta 100"))),
            Reply.Done.of(" ", listOf(AssistantAction.Navigate("Rua Augusta 100")), null))
        assertNull(Reply.Done.of("", emptyList(), null))
    }

    @Test
    fun `the prompt carries the location and the actions`() {
        val withPlace = AssistantPrompt.system(LocalDate.of(2026, 12, 14), "Russian", true, "Rua X 1, Cascais (coordinates 38.7, -9.4)")
        assertTrue("The car is now at: Rua X 1, Cascais" in withPlace)
        assertTrue("navigate" in withPlace && "play_music" in withPlace && "set_language" in withPlace)
        assertTrue("never say you can't control" in withPlace)
        assertTrue("don't know where the car is" in AssistantPrompt.system(LocalDate.of(2026, 12, 14), "English", false))
    }

    @Test
    fun `the answer language can be set apart from the spoken one, and back`() {
        assertEquals(AssistantAction.SetAnswerLanguage(SpeechLanguage.ENGLISH), AssistantTools.action("set_answer_language", args("language" to "en-US")))
        assertEquals(AssistantAction.SetAnswerLanguage(null), AssistantTools.action("set_answer_language", args("language" to "same")))
        assertNull(AssistantTools.action("set_answer_language", args("language" to "klingon")))
        assertTrue(AssistantAction.SetAnswerLanguage(null).isSetting && AssistantAction.SetLanguage(SpeechLanguage.RUSSIAN).isSetting)
        assertTrue(!AssistantAction.Navigate("x").isSetting)
    }

    @Test
    fun `the prompt says which language to answer in`() {
        val day = LocalDate.of(2026, 12, 14)
        assertTrue("always reply in English" in AssistantPrompt.system(day, "Russian", false, answerLanguageName = "English"))
        assertTrue("reply in the language the user speaks" in AssistantPrompt.system(day, "Russian", false))
    }

    @Test
    fun `the user's profile and the end word go into the prompt only when there are any`() {
        val day = LocalDate.of(2026, 12, 14)
        val with = AssistantPrompt.system(day, "Russian", false, profile = "Home: Rua X 1, Cascais", endWord = true)
        assertTrue("<about_user>\nHome: Rua X 1, Cascais\n</about_user>" in with)
        assertTrue("\"home\"" in with)
        assertTrue("\"over\"" in with)
        val without = AssistantPrompt.system(day, "Russian", false, profile = "  ")
        assertTrue("about_user" !in without && "radio word" !in without)
    }

    @Test
    fun `the voice-mode prompt says the model hears the user, searches with look_up and knows the earlier talk`() {
        val day = LocalDate.of(2026, 12, 15)
        val live = AssistantPrompt.system(
            day, "Russian", false, live = true, earlier = listOf(Turn.user("Hi"), Turn.assistant("Hello")),
        )
        assertTrue("You hear the user directly" in live)
        assertTrue("look_up" in live)
        assertTrue("<earlier>\nUser: Hi\nYou: Hello\n</earlier>" in live)
        assertTrue("text-to-speech" !in live)
        val text = AssistantPrompt.system(day, "Russian", false, earlier = listOf(Turn.user("Hi")))
        assertTrue("earlier" !in text && "look_up" !in text)
    }
}
