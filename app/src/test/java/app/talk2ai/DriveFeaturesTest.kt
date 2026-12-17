@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package app.talk2ai

import app.talk2ai.assistant.*
import app.talk2ai.assistant.http.OpenAiProtocol
import app.talk2ai.live.*
import app.talk2ai.car.CarStatus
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
        assertEquals("Listening…", app.talk2ai.car.paneStatus(session, CarStatus(true)))
        assertEquals("Stopped · Wake off", app.talk2ai.car.paneStatus(TalkState(message = address), CarStatus()))
        assertEquals("Say “Hey Jarvis”", app.talk2ai.car.paneStatus(TalkState(), CarStatus(true)))
        assertEquals("Wake off", app.talk2ai.car.paneStatus(TalkState(), CarStatus()))
        assertTrue(app.talk2ai.car.paneStatus(TalkState(), CarStatus(true, true)).contains("Yo"))
    }

    @Test fun paneCanShowRealSpeechProgressWithoutShowingTheAddress() {
        val pack = app.talk2ai.voice.SpeechPack(SpeechLanguage.RUSSIAN,
            app.talk2ai.voice.SpeechPack.Stage.DOWNLOADING, 42)
        val state = TalkState(transcript = listOf(Turn.user(address)),
            message = app.talk2ai.voice.SpeechListener.LANGUAGE_MISSING.message)
        assertEquals("Russian speech · Downloading 42%", app.talk2ai.car.paneStatus(state, CarStatus(pack = pack)))
        assertEquals("Wake off", app.talk2ai.car.paneStatus(state.copy(message = null), CarStatus(pack = pack)))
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

    @Test fun realtimeCannotCombineLocalReviewWithOtherActions() {
        val done = response("completed")
        val call = done.calls.single()
        for (name in listOf("navigate", "navigate_waze", "whatsapp_call", "call_contact", "compose_sms", "reply_message")) {
            val review = call.copy(name = name)
            assertTrue(review.needsLocalReview())
            val extra = call.copy(name = "play_music", callId = "other")
            assertFalse(LiveCalls().accept(done.copy(calls = listOf(review, extra))))
            assertTrue(LiveCalls().accept(done.copy(calls = listOf(review))))
        }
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

    @Test fun failedConfirmationReportsRecognitionFailureWithoutHandingOff() = runTest {
        val engine = engine()
        engine.start(object : Listener {
            override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard =
                if (followUp) Heard.Failed("Missing speech pack") else Heard.Speech("Drive to $address")
        })
        advanceUntilIdle()
        assertTrue(acted.isEmpty())
        assertEquals("Missing speech pack", engine.state.value.message)
        assertEquals("Missing speech pack", spoken.last())
    }

    @Test fun carHandoffUsesPlusSeparatedWordsAndPreservesUnicodeAndLiteralPlus() {
        val destination = "Улица $address + 2 & 3 #4"
        val uri = app.talk2ai.actions.carDestination(destination)
        assertTrue(uri.startsWith("geo:0,0?q="))
        assertTrue(uri.contains("+%2B+2+%26+3+%234"))
        assertFalse(uri.contains("%20"))
        assertEquals(destination, java.net.URLDecoder.decode(uri.substringAfter("?q="), "UTF-8"))
        assertEquals("navigate", route.toolName)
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

    @Test fun liveWaitsForOpenAndNeverActsOnAPartialYes() = runTest {
        val engine = engine()
        var liveClosed = false
        var opened = false
        val listener = object : Listener {
            override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard =
                error("Confirmation needs its own recorder")
            override suspend fun confirm(onOpen: () -> Unit, onPartial: (String) -> Unit): Heard {
                assertTrue(liveClosed)
                assertTrue(spoken.single().contains(address))
                assertEquals(TalkState.Phase.SPEAKING, engine.state.value.phase)
                onOpen()
                opened = true
                assertEquals(TalkState.Phase.LISTENING, engine.state.value.phase)
                onPartial("Yes")
                assertTrue(acted.isEmpty())
                return Heard.Speech("Yes, but wait.")
            }
        }
        engine.startLive(listener) { _, events ->
            events.act(route)
            liveClosed = true
            null
        }
        advanceUntilIdle()
        assertTrue(opened)
        assertTrue(acted.isEmpty())
        assertEquals("Navigation cancelled", engine.state.value.message)
    }

    @Test fun hangingApprovalAndPartialYesTimeOutWithoutActing() = runTest {
        val engine = engine()
        var closed = false
        val listener = object : Listener {
            override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard = Heard.Speech("navigate")
            override suspend fun confirm(onOpen: () -> Unit, onPartial: (String) -> Unit): Heard {
                onOpen()
                onPartial("yes")
                try { awaitCancellation() } finally { closed = true }
            }
        }
        engine.start(listener)
        runCurrent()
        assertTrue(engine.state.value.active)
        advanceUntilIdle()
        assertEquals(5_500L, testScheduler.currentTime)
        assertTrue(closed)
        assertFalse(engine.state.value.active)
        assertTrue(acted.isEmpty())
        assertEquals("Navigation cancelled", engine.state.value.message)
    }

    @Test fun noAndAmbiguousSpeechCancelWithoutFollowUpOrDelay() = runTest {
        for (answer in listOf("no", "нет", "לא", "yes no", "yes, wait")) {
            val engine = engine()
            engine.startLive(listen(answer)) { _, events -> events.act(route) }
            advanceUntilIdle()
            assertFalse(engine.state.value.active)
            assertTrue(acted.isEmpty())
        }
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun carTapIsBoundToOnePromptAndCancelsTheRecorder() = runTest {
        val engine = engine()
        var closed = 0
        val waiting = object : Listener {
            override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard {
                try { awaitCancellation() } finally { closed++ }
            }
        }
        engine.startLive(waiting) { _, events -> events.act(route) }
        runCurrent()
        val first = requireNotNull(engine.state.value.confirmationId)
        engine.answerConfirmation(first, false)
        advanceUntilIdle()
        assertTrue(acted.isEmpty())
        assertEquals(1, closed)
        engine.startLive(waiting) { _, events -> events.act(route) }
        runCurrent()
        val second = requireNotNull(engine.state.value.confirmationId)
        engine.answerConfirmation(first, true)
        runCurrent()
        assertTrue(acted.isEmpty())
        engine.answerConfirmation(second, true)
        engine.answerConfirmation(second, true)
        advanceUntilIdle()
        assertEquals(listOf(route), acted)
        assertEquals(2, closed)
        assertNull(engine.state.value.confirmationId)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun aClearRefusalOrCorrectionNeverGetsAnotherLanguagePass() {
        for (text in listOf("нет", "No.", "לא", "stop", "yes", "yes but wait", "да нет", "não")) {
            assertFalse(text, RouteCheck.tryOtherLanguage(text))
        }
        assertTrue(RouteCheck.tryOtherLanguage("ес"))
    }

    @Test fun liveAllowsOneEnglishYesAfterRussianReadback() = runTest {
        val engine = engine()
        engine.startLive(listen("Yes!")) { _, events -> events.act(route) }
        advanceUntilIdle()
        assertEquals(listOf(route), acted)
        assertTrue(spoken.single().contains("сигнала"))
        assertFalse(engine.state.value.active)
    }

    @Test fun confirmationIncludesEnglishEvenWhenBothSpeechLanguagesDiffer() {
        val en = SpeechLanguage.ENGLISH
        val ru = SpeechLanguage.RUSSIAN
        val he = SpeechLanguage.HEBREW
        assertEquals(en, app.talk2ai.voice.confirmationAlternate(ru, ru, he))
        assertEquals(en, app.talk2ai.voice.confirmationAlternate(he, ru, he))
        assertEquals(ru, app.talk2ai.voice.confirmationAlternate(en, ru, null))
        assertNull(app.talk2ai.voice.confirmationAlternate(en, en, null))
    }

    @Test fun phoneHandoffRequestsDirectionsAndKeepsOneEncodedDestination() {
        val value = "Oceanário + 2 & 3 #4, $address"
        val uri = app.talk2ai.actions.phoneDestination(value)
        assertTrue(uri.startsWith("google.navigation:q=Ocean%C3%A1rio%20%2B"))
        assertTrue(uri.endsWith("&mode=d"))
        assertEquals(1, uri.count { it == '&' })
        assertEquals(value, java.net.URLDecoder.decode(uri.substringAfter("q=").substringBefore("&"), "UTF-8"))
    }

    @Test fun readbackKeepsAccentedLatinAddressesTogether() {
        val parts = app.talk2ai.voice.SpokenText.parts("Едем в Oceanário de Lisboa? Скажите да.", SpeechLanguage.RUSSIAN.locale)
        assertEquals(listOf("ru", "en", "ru"), parts.map { it.locale.language })
        assertEquals("Oceanário de Lisboa?", parts[1].text)
    }
}
