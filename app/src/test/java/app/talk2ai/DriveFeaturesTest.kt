@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package app.talk2ai

import app.talk2ai.assistant.*
import app.talk2ai.assistant.http.OpenAiProtocol
import app.talk2ai.live.*
import app.talk2ai.settings.Memory
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.talk.*
import app.talk2ai.voice.mergeSpeech
import app.talk2ai.wake.WakePhrase
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DriveFeaturesTest {
    private val address = "דיזנגוף 50, תל אביב"
    private val route = AssistantAction.Navigate(address)

    @Test fun paneHidesSpeechAndErrors() {
        val session = TalkState(TalkState.Phase.LISTENING, listOf(Turn.user(address)), partial = address)
        assertEquals("Listening…", app.talk2ai.car.paneStatus(session, true))
        assertEquals("Stopped · Back for details", app.talk2ai.car.paneStatus(TalkState(message = address), false))
        assertEquals("Say “Hey Jarvis”", app.talk2ai.car.paneStatus(TalkState(), true))
        assertEquals("Ready", app.talk2ai.car.paneStatus(TalkState(), false))
    }

    @Test fun optionalProviderNames() {
        fun phrase(words: String, enabled: Boolean, confidence: Double = 0.94) = WakePhrase.match(
            buildJsonObject {
                putJsonArray("result") { words.split(" ").forEach { addJsonObject { put("word", it); put("conf", confidence) } } }
            }.toString(), enabled)
        assertEquals(WakePhrase.DEFAULT, phrase("hey jarvis", false))
        assertEquals(Provider.DOT, phrase("yo dot", true)?.provider)
        assertEquals(Provider.CLAUDE, phrase("yo claude", true)?.provider)
        assertEquals(Provider.GEMINI, phrase("yo gemini", true)?.provider)
        assertEquals(Provider.CHATGPT, phrase("yo chat g p t", true)?.provider)
        assertNull(phrase("yo claude", false))
        assertNull(phrase("yo dot", true, 0.6))
        assertNull(phrase("go dot", true))
        assertNull(phrase("yo dot please", true))
    }

    @Test fun addressUsesItsOwnVoice() {
        val pieces = app.talk2ai.voice.SpokenText.parts("Едем на $address? Скажите да.", SpeechLanguage.RUSSIAN.locale)
        assertEquals(listOf("ru", "he", "ru"), pieces.map { it.locale.language })
        assertTrue(pieces[1].text.contains("50"))
    }

    @Test fun preserveLastAddressSegment() {
        val start = listOf("Отвези меня на")
        val full = "Отвези меня на $address"
        assertEquals(full, mergeSpeech(start, address))
        assertEquals(full, mergeSpeech(start, full))
        assertEquals(full, mergeSpeech(start + address, address))
    }

    @Test fun rememberReplaceAndForget() {
        fun input(fact: String) = buildJsonObject { put("fact", fact) }
        val call = AssistantTools.action("remember", input(" Work = $address ")) as AssistantAction.Remember
        assertEquals("work", call.key)
        assertEquals(address, call.value)
        val saved = Memory.decode(Memory.encode(mapOf("work" to "old") + (call.key to call.value)))
        assertEquals(mapOf("work" to address), saved)
        val prompt = AssistantPrompt.system(LocalDate.now(), "Russian", false, profile = Memory.describe("My profile", saved))
        assertTrue(prompt.contains(address))
        val remove = AssistantTools.action("forget", buildJsonObject { put("key", "WORK") }) as AssistantAction.Forget
        assertEquals("My profile", Memory.describe("My profile", saved - remove.key))
        assertNull(AssistantTools.action("remember", input("name=")))
        assertNull(AssistantTools.action("remember", input("=test")))
    }

    @Test fun voiceSearchCanBeCompletelyDisabled() {
        val prompt = AssistantPrompt.system(LocalDate.now(), "Russian", false, live = true)
        val config = RealtimeProtocol.sessionUpdate(prompt, search = false)
        assertFalse(config.toString().contains("look_up"))
        assertTrue(config.toString().contains("remember"))
    }

    private fun response(status: String, itemStatus: String = "completed"): LiveEvent.ResponseDone {
        val json = """{"type":"response.done","response":{"status":"$status","id":"r1","output":[
            {"type":"function_call","status":"$itemStatus","call_id":"c1","name":"navigate","arguments":"{\"destination\":\"$address\"}"}]}}"""
        return RealtimeProtocol.parse(json, AiModel.GPT_REALTIME) as LiveEvent.ResponseDone
    }

    @Test fun onlySuccessfulFinalItemsCanNavigateOnce() {
        val gate = LiveCalls()
        listOf("cancelled", "incomplete", "failed").forEach { assertFalse(gate.accept(response(it))) }
        assertFalse(gate.accept(response("completed", "incomplete")))
        val ok = response("completed")
        assertTrue(gate.accept(ok))
        assertEquals(route, RealtimeProtocol.action(ok.calls.single()))
        assertFalse(gate.accept(ok))
    }

    @Test fun textTruncationIsNotAnAction() {
        val json = """{"status":"incomplete","output":[{"type":"function_call","name":"navigate","arguments":"{\"destination\":\"$address\"}"}]}"""
        assertTrue(OpenAiProtocol.parse(Json.parseToJsonElement(json).jsonObject, AiModel.GPT_SOL) is Reply.Failed)
    }

    private val spoken = mutableListOf<String>()
    private val acted = mutableListOf<AssistantAction>()
    private var focusGranted = true
    private fun TestScope.engine(assistant: Assistant = Assistant { Reply.Done("Going", actions = listOf(route)) }) =
        TalkEngine(this, assistant, Voice { spoken += it }, object : Focus {
            override fun acquire(onLost: () -> Unit) = focusGranted
            override fun release() {}
        }, { false }, object : ActionRunner {
            override fun confirmation(destination: String) = RouteCheck.question(destination, SpeechLanguage.RUSSIAN)
            override suspend fun run(action: AssistantAction): String? { acted += action; return null }
        })

    private fun listen(vararg words: String) = object : Listener {
        private val remaining = ArrayDeque(words.toList())
        override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard =
            remaining.removeFirstOrNull()?.let { Heard.Speech(it) } ?: Heard.Silence
    }

    @Test fun onlyAnExplicitYesStartsTheRoute() = runTest {
        val engine = engine()
        listOf("нет", "да, но другой дом", "no", "да!").forEach {
            engine.start(listen("Отвези меня на $address", it))
            advanceUntilIdle()
        }
        assertEquals(listOf(route), acted)
        assertEquals(2, engine.state.value.transcript.size)
        assertTrue(spoken.first().contains(address))
        assertTrue(RouteCheck.accepted("כן"))
        assertFalse(RouteCheck.accepted("yes but wait"))
    }

    @Test fun focusDenialStopsBothCarPaths() = runTest {
        val engine = engine()
        focusGranted = false
        engine.start(listen("Drive", "yes"), requireFocus = true)
        advanceUntilIdle()
        engine.startLive(requireFocus = true) { _, _ -> error("Should not open a socket") }
        advanceUntilIdle()
        assertTrue(acted.isEmpty())
        assertTrue(engine.state.value.message!!.contains("Audio busy"))
    }

    @Test fun stopWhileThinkingDiscardsTheQuestion() = runTest {
        var first = true
        var sent = emptyList<Turn>()
        val engine = engine(Assistant {
            if (first) { first = false; awaitCancellation() }
            sent = it
            Reply.Done("Sunny.")
        })
        engine.start(listen("Drive home"))
        runCurrent()
        engine.stop()
        advanceUntilIdle()
        engine.start(listen("Weather?"))
        advanceUntilIdle()
        assertEquals(listOf(Turn.user("Weather?")), sent)
    }

    @Test fun lateTranscriptsPreserveOrderAndErrorsAreAudible() = runTest {
        val engine = engine()
        engine.startLive { _, events ->
            val queue = LiveTurns(events)
            queue.stopped("a")
            queue.answered("One")
            queue.stopped("b")
            queue.heard(LiveEvent.Heard("Second", "b"))
            queue.answered("Two")
            queue.heard(LiveEvent.Heard("First", "a"))
            "Connection lost"
        }
        advanceUntilIdle()
        assertEquals(listOf("First", "One", "Second", "Two"), engine.state.value.transcript.map { it.text })
        assertEquals(listOf("Connection lost"), spoken)
    }

    @Test fun liveNavigationUsesAFreshLocalConfirmation() = runTest {
        val engine = engine()
        engine.startLive(listen("כן")) { _, events ->
            events.act(route)
            assertTrue(acted.isEmpty())
            null
        }
        advanceUntilIdle()
        assertEquals(listOf(route), acted)
    }
}
