@file:OptIn(ExperimentalCoroutinesApi::class)

package app.talk2ai.talk

import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkEngineTest {

    private class FakeListener(vararg heard: Heard, private val partial: String? = null) : Listener {
        val queue = ArrayDeque(heard.toList())
        val followUps = mutableListOf<Boolean>()
        var hang = false

        override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard {
            followUps += followUp
            partial?.let(onPartial)
            if (hang) awaitCancellation()
            return queue.removeFirstOrNull() ?: Heard.Silence
        }
    }

    private class FakeAssistant(vararg replies: Reply) : Assistant {
        val queue = ArrayDeque(replies.toList())
        val received = mutableListOf<List<Turn>>()

        override suspend fun reply(history: List<Turn>): Reply {
            received += history
            return queue.removeFirst()
        }
    }

    private class FakeVoice : Voice {
        val said = mutableListOf<String>()
        var hang = false

        override suspend fun say(text: String) {
            said += text
            if (hang) awaitCancellation()
        }
    }

    private class FakeFocus(private val granted: Boolean = true) : Focus {
        var acquired = 0
        var released = 0
        var onLost: (() -> Unit)? = null

        override fun acquire(onLost: () -> Unit): Boolean {
            acquired++
            this.onLost = onLost
            return granted
        }

        override fun release() {
            released++
        }
    }

    @Test fun ordinaryQuestionsBypassLocalContactRouting() = runTest {
        val questions = listOf("Call me a taxi", "phone number of the pharmacy",
            "reply with a short answer", "ответь мне по-русски")
        for (text in questions) {
            assertNull(text, ContactCommands.parse(text))
            val h = harness(Reply.Done("OK"))
            h.engine.start(FakeListener(Heard.Speech(text)))
            advanceUntilIdle()
            assertEquals(text, listOf(listOf(Turn.user(text))), h.assistant.received)
            assertEquals(listOf("OK"), h.voice.said)
            assertTrue(h.ran.isEmpty())
        }
    }

    @Test fun unresolvedPhoneAndReplyCandidatesFallThroughOnceButExplicitRequestsStayLocal() = runTest {
        val assistant = FakeAssistant(Reply.Done("One"), Reply.Done("Two"))
        val voice = FakeVoice()
        val actions = object : ActionRunner {
            override suspend fun run(action: AssistantAction): String? = error("No actions")
            override suspend fun prepare(request: AssistantAction.Contact) = ContactPlan.Unmatched("Unavailable")
        }
        val engine = TalkEngine(this, assistant, voice, FakeFocus(), { false }, actions)
        val ordinary = listOf("Call of the wild author", "Reply concisely")
        for (text in ordinary + listOf("Text Jo saying hello", "Call Jo on WhatsApp", "Read my message")) {
            engine.start(FakeListener(Heard.Speech(text)))
            advanceUntilIdle()
        }
        assertEquals(ordinary, assistant.received.map { it.last().text })
        assertEquals(listOf("One", "Two", "Unavailable", "Unavailable", "Unavailable"), voice.said)
    }

    @Test fun matchedCallsAndRepliesPrepareOnceAndKeepReadbacksPrivate() = runTest {
        val assistant = FakeAssistant()
        val voice = FakeVoice().apply { hang = true }
        val prepared = mutableListOf<AssistantAction.Operation>()
        val actions = object : ActionRunner {
            override suspend fun run(action: AssistantAction): String? = error("No actions")
            override suspend fun prepare(request: AssistantAction.Contact): ContactPlan {
                prepared += request.operation
                return ContactPlan.Confirm("Private details") { error("No approval") }
            }
        }
        val engine = TalkEngine(this, assistant, voice, FakeFocus(), { false }, actions)
        for (text in listOf("Call Alex", "Reply I'm outside")) {
            engine.start(FakeListener(Heard.Speech(text)))
            runCurrent()
            assertTrue(engine.state.value.privateReadback)
            assertEquals("Private details", engine.state.value.local)
            engine.stop()
            advanceUntilIdle()
            assertNull(engine.state.value.local)
        }
        assertEquals(listOf(AssistantAction.Operation.PHONE, AssistantAction.Operation.REPLY), prepared)
        assertTrue(assistant.received.isEmpty())
    }

    @Test fun contactActionsAreLocalAndRequireSeparateApproval() = runTest {
        val assistant = FakeAssistant()
        val voice = FakeVoice()
        val executed = mutableListOf<AssistantAction.Contact>()
        val actions = object : ActionRunner {
            override suspend fun run(action: AssistantAction): String? = error("No unconfirmed effects")
            override suspend fun prepare(request: AssistantAction.Contact) = ContactPlan.Confirm("Approve?") {
                executed.add(request)
                null
            }
        }
        val engine = TalkEngine(this, assistant, voice, FakeFocus(), { true }, actions)
        for (answer in listOf(Heard.Silence, Heard.Speech("no"), Heard.Speech("yes but wait"))) {
            engine.start(FakeListener(Heard.Speech("Call Кошка on whatsapp"), answer))
            advanceUntilIdle()
            assertTrue(executed.isEmpty())
        }
        engine.start(FakeListener(Heard.Speech("Call Кошка on whatsapp"), Heard.Speech("да")))
        advanceUntilIdle()
        assertEquals(AssistantAction.Contact(AssistantAction.Operation.WHATSAPP, "Кошка"), executed.single())
        engine.startLive(FakeListener(Heard.Speech("כן"))) { _, events ->
            val result = events.act(AssistantAction.Contact(AssistantAction.Operation.REPLY, body = "👍"))
            assertEquals(1, executed.size)
            result
        }
        advanceUntilIdle()
        assertEquals("👍", executed.last().body)
        assertTrue(assistant.received.isEmpty())
        assertTrue(engine.state.value.transcript.isEmpty())
    }

    @Test fun wazeExplainsBeforeHandoffForSavedAndConfirmedRoutesWithoutClaimingSuccess() = runTest {
        val route = AssistantAction.Navigate("Test", waze = true)
        val reply = Reply.Done("Waze started", actions = listOf(route))
        val voice = FakeVoice()
        val message = "Android Auto chooses the map app."
        var requireApproval = false
        var sent = 0
        val runner = object : ActionRunner {
            override suspend fun run(action: AssistantAction): String? = error("Use the navigation path")
            override fun confirmation(destination: String) = if (requireApproval) "Confirm?" else null
            override suspend fun navigate(route: AssistantAction.Navigate, announce: suspend (String) -> Unit): String? {
                announce(message)
                assertEquals(message, voice.said.last())
                sent++
                return null
            }
        }
        val engine = TalkEngine(this, FakeAssistant(reply), voice, FakeFocus(), { true }, runner)
        engine.start(FakeListener(Heard.Speech("Waze home")))
        runCurrent()
        assertEquals(listOf(message), voice.said)
        assertEquals(message, engine.state.value.local)
        assertNull(engine.state.value.message)
        requireApproval = true
        engine.startLive(FakeListener(Heard.Speech("no"))) { _, events -> events.act(route) }
        runCurrent()
        assertEquals(1, sent)
        assertNull(engine.state.value.local)
        engine.startLive(FakeListener(Heard.Speech("yes"))) { _, events -> events.act(route) }
        runCurrent()
        assertEquals(2, sent)
        assertEquals(message, engine.state.value.local)
        advanceUntilIdle()
        assertNull(engine.state.value.local)
    }

    @Test fun pendingCallInstructionsRemainLocalAndNewChatClearsThem() = runTest {
        val voice = FakeVoice()
        val message = "When parked, tap the notification."
        val runner = object : ActionRunner {
            override suspend fun run(action: AssistantAction): String? = error("No direct action")
            override suspend fun prepare(request: AssistantAction.Contact) = ContactPlan.Confirm("Call?") { message }
        }
        val engine = TalkEngine(this, FakeAssistant(), voice, FakeFocus(), { true }, runner)
        engine.start(FakeListener(Heard.Speech("Call Alex on WhatsApp"), Heard.Speech("yes")))
        runCurrent()
        assertEquals(listOf("Call?", message), voice.said)
        assertEquals(message, engine.state.value.local)
        assertTrue(engine.state.value.transcript.isEmpty())
        assertFalse(engine.state.value.active)
        engine.newConversation()
        assertNull(engine.state.value.local)
        advanceUntilIdle()
        assertEquals(TalkState(), engine.state.value)
    }

    @Test fun localMessageDoesNotReachTheModelOrStartAnotherTurn() = runTest {
        val h = harness(Reply.Done("OK"))
        h.engine.announce("private text 👋")
        advanceUntilIdle()
        assertEquals(listOf("private text 👋"), h.voice.said)
        assertNull(h.engine.state.value.local)
        h.engine.start(FakeListener(Heard.Speech("Hello")))
        advanceUntilIdle()
        assertEquals(listOf(Turn.user("Hello")), h.assistant.received.single())
    }

    private class Harness(scope: CoroutineScope, vararg replies: Reply, followUp: Boolean = false, focusGranted: Boolean = true) {
        val assistant = FakeAssistant(*replies)
        val voice = FakeVoice()
        val focus = FakeFocus(focusGranted)
        var followUpOn = followUp
        val ran = mutableListOf<AssistantAction>()
        var actionProblem: String? = null
        /** How many things had been said when each action ran. */
        val saidBefore = mutableListOf<Int>()
        val engine = TalkEngine(scope, assistant, voice, focus, followUp = { followUpOn }) { action ->
            ran += action
            saidBefore += voice.said.size
            actionProblem
        }
    }

    private fun TestScope.harness(vararg replies: Reply, followUp: Boolean = false, focusGranted: Boolean = true) =
        Harness(this, *replies, followUp = followUp, focusGranted = focusGranted)

    @Test
    fun `one question is answered aloud and the conversation ends`() = runTest {
        val h = harness(Reply.Done("Paris."))
        h.engine.start(FakeListener(Heard.Speech("Capital of France?")))
        advanceUntilIdle()

        assertEquals(listOf("Paris."), h.voice.said)
        assertEquals(listOf(Turn.user("Capital of France?"), Turn.assistant("Paris.")), h.engine.state.value.transcript)
        assertEquals(TalkState.Phase.IDLE, h.engine.state.value.phase)
        assertNull(h.engine.state.value.message)
        assertEquals(1, h.focus.acquired)
        assertEquals(1, h.focus.released)
    }

    @Test
    fun `an answer the assistant already read out is kept but not said again`() = runTest {
        val h = harness(Reply.Done("Sunny, 16 degrees.", spoken = true))
        h.engine.start(FakeListener(Heard.Speech("Weather tomorrow?")))
        advanceUntilIdle()

        assertTrue(h.voice.said.isEmpty())
        assertEquals(listOf(Turn.user("Weather tomorrow?"), Turn.assistant("Sunny, 16 degrees.")), h.engine.state.value.transcript)
    }

    @Test
    fun `with follow-up on it listens again and ends quietly on silence`() = runTest {
        val h = harness(Reply.Done("Paris."), Reply.Done("About two million."), followUp = true)
        val listener = FakeListener(Heard.Speech("Capital of France?"), Heard.Speech("How many people?"), Heard.Silence)
        h.engine.start(listener)
        advanceUntilIdle()

        assertEquals(listOf(false, true, true), listener.followUps)
        assertEquals(4, h.engine.state.value.transcript.size)
        assertEquals(listOf(Turn.user("Capital of France?"), Turn.assistant("Paris."), Turn.user("How many people?")), h.assistant.received[1])
        assertNull(h.engine.state.value.message)
    }

    @Test
    fun `silence on the first listen says nothing was heard and asks no one`() = runTest {
        val h = harness()
        h.engine.start(FakeListener(Heard.Silence))
        advanceUntilIdle()

        assertEquals(TalkEngine.MSG_NOTHING_HEARD, h.engine.state.value.message)
        assertTrue(h.assistant.received.isEmpty())
        assertTrue(h.voice.said.isEmpty())
    }

    @Test
    fun `a failed answer is spoken and the unanswered question is not kept`() = runTest {
        val h = harness(Reply.Failed("Claude is busy"), Reply.Done("Paris."))
        h.engine.start(FakeListener(Heard.Speech("Capital of France?")))
        advanceUntilIdle()

        assertEquals(listOf("Claude is busy"), h.voice.said)
        assertEquals("Claude is busy", h.engine.state.value.message)
        assertTrue(h.engine.state.value.transcript.isEmpty())

        h.engine.start(FakeListener(Heard.Speech("Capital of France?")))
        advanceUntilIdle()
        assertEquals(listOf(Turn.user("Capital of France?")), h.assistant.received[1])
    }

    @Test
    fun `a listening failure is spoken without asking the assistant`() = runTest {
        val h = harness()
        h.engine.start(FakeListener(Heard.Failed("Allow the microphone")))
        advanceUntilIdle()

        assertEquals(listOf("Allow the microphone"), h.voice.said)
        assertEquals("Allow the microphone", h.engine.state.value.message)
        assertTrue(h.assistant.received.isEmpty())
    }

    @Test
    fun `the conversation carries over to the next tap until a new one is started`() = runTest {
        val h = harness(Reply.Done("Paris."), Reply.Done("About two million."), Reply.Done("Hello."))
        h.engine.start(FakeListener(Heard.Speech("Capital of France?")))
        advanceUntilIdle()
        h.engine.start(FakeListener(Heard.Speech("How many people?")))
        advanceUntilIdle()
        assertEquals(3, h.assistant.received[1].size)

        h.engine.newConversation()
        assertTrue(h.engine.state.value.transcript.isEmpty())
        h.engine.start(FakeListener(Heard.Speech("Hi")))
        advanceUntilIdle()
        assertEquals(listOf(Turn.user("Hi")), h.assistant.received[2])
    }

    @Test
    fun `stop while speaking ends the turn and releases the audio`() = runTest {
        val h = harness(Reply.Done("A long answer"), followUp = true)
        h.voice.hang = true
        h.engine.start(FakeListener(Heard.Speech("Tell me a story")))
        runCurrent()
        assertEquals(TalkState.Phase.SPEAKING, h.engine.state.value.phase)

        h.engine.stop()
        advanceUntilIdle()
        assertEquals(TalkState.Phase.IDLE, h.engine.state.value.phase)
        assertEquals(1, h.focus.released)
        assertEquals(2, h.engine.state.value.transcript.size)
    }

    @Test fun delayedLossFromOldSessionCannotCancelTheNextOne() = runTest {
        val h = harness()
        h.engine.startLive { _, _ -> null }
        advanceUntilIdle()
        val stale = h.focus.onLost!!
        h.engine.startLive { _, events -> events.listening(); awaitCancellation() }
        runCurrent()
        stale()
        runCurrent()
        assertTrue(h.engine.state.value.active)
        h.engine.stop()
        advanceUntilIdle()
    }

    @Test fun firstListenIsNotAFollowUpJustBecauseHistoryExists() = runTest {
        val h = harness()
        h.engine.startLive { _, events -> events.heard("First"); events.said("Done"); null }
        advanceUntilIdle()
        h.engine.startLive { _, events ->
            events.listening()
            assertFalse(h.engine.state.value.followUp)
            events.heard("Next")
            events.said("OK")
            events.listening()
            assertTrue(h.engine.state.value.followUp)
            null
        }
        advanceUntilIdle()
    }

    @Test
    fun `losing the audio focus stops the conversation`() = runTest {
        val h = harness()
        val listener = FakeListener().apply { hang = true }
        h.engine.start(listener)
        runCurrent()
        assertEquals(TalkState.Phase.LISTENING, h.engine.state.value.phase)

        h.focus.onLost!!.invoke()
        advanceUntilIdle()
        assertEquals(TalkState.Phase.IDLE, h.engine.state.value.phase)
    }

    @Test
    fun `without audio focus the conversation still runs, and nothing is released`() = runTest {
        val h = harness(Reply.Done("Paris."), focusGranted = false)
        h.engine.start(FakeListener(Heard.Speech("Capital of France?")))
        advanceUntilIdle()

        assertEquals(listOf("Paris."), h.voice.said)
        assertEquals(0, h.focus.released)
    }

    @Test
    fun `what is recognized so far shows while listening`() = runTest {
        val h = harness()
        val listener = FakeListener(partial = "Capital of").apply { hang = true }
        h.engine.start(listener)
        runCurrent()

        assertEquals("Capital of", h.engine.state.value.partial)
        h.engine.stop()
        advanceUntilIdle()
        assertNull(h.engine.state.value.partial)
    }

    @Test
    fun `a second tap while talking doesn't start a second conversation`() = runTest {
        val h = harness()
        val first = FakeListener().apply { hang = true }
        val second = FakeListener(Heard.Speech("ignored"))
        h.engine.start(first)
        runCurrent()
        h.engine.start(second)
        runCurrent()

        assertTrue(second.followUps.isEmpty())
        assertFalse(h.engine.state.value.phase == TalkState.Phase.IDLE)
        h.engine.stop()
        advanceUntilIdle()
    }

    @Test
    fun `navigation starts after the reply is said, and the app stops listening`() = runTest {
        val go = AssistantAction.Navigate("Rua Augusta 100, Lisboa")
        val h = harness(Reply.Done("Starting navigation.", actions = listOf(go)), followUp = true)
        val listener = FakeListener(Heard.Speech("Take me to Rua Augusta"))
        h.engine.start(listener)
        advanceUntilIdle()

        assertEquals(listOf("Starting navigation."), h.voice.said)
        assertEquals(listOf(go), h.ran)
        assertEquals(listOf(1), h.saidBefore)
        assertEquals(listOf(false), listener.followUps) // no follow-up listen over the navigation voice
        assertNull(h.engine.state.value.message)
    }

    @Test
    fun `a language switch happens before the confirmation is spoken, and the talk goes on`() = runTest {
        val switch = AssistantAction.SetLanguage(SpeechLanguage.RUSSIAN)
        val h = harness(Reply.Done("Хорошо.", actions = listOf(switch)), followUp = true)
        val listener = FakeListener(Heard.Speech("Switch to Russian"))
        h.engine.start(listener)
        advanceUntilIdle()

        assertEquals(listOf(switch), h.ran)
        assertEquals(listOf(0), h.saidBefore) // switched before "Хорошо." was said
        assertEquals(listOf("Хорошо."), h.voice.said)
        assertEquals(listOf(false, true), listener.followUps) // and kept listening
    }

    @Test
    fun `an action that can't be done is said and shown`() = runTest {
        val h = harness(Reply.Done("Playing Kino.", actions = listOf(AssistantAction.PlayMusic("Kino"))))
        h.actionProblem = "Start YouTube Music once, then ask me again"
        h.engine.start(FakeListener(Heard.Speech("Play Kino")))
        advanceUntilIdle()

        assertEquals(listOf("Playing Kino.", "Start YouTube Music once, then ask me again"), h.voice.said)
        assertEquals("Start YouTube Music once, then ask me again", h.engine.state.value.message)
    }

    @Test
    fun `a live conversation keeps the screen and the history, and runs its actions`() = runTest {
        val h = harness()
        val go = AssistantAction.Navigate("Rua Augusta 100, Lisboa")
        val phases = mutableListOf<TalkState.Phase>()
        var seenHistory: List<Turn>? = null
        h.engine.startLive { history, events ->
            seenHistory = history
            events.listening(); phases += h.engine.state.value.phase
            events.partial("Take me")
            assertEquals("Take me", h.engine.state.value.partial)
            events.heard("Take me to Rua Augusta")
            events.thinking(); phases += h.engine.state.value.phase
            events.speaking(); phases += h.engine.state.value.phase
            events.said("On our way.")
            events.act(go)
        }
        advanceUntilIdle()

        assertEquals(emptyList<Turn>(), seenHistory)
        assertEquals(listOf(TalkState.Phase.LISTENING, TalkState.Phase.THINKING, TalkState.Phase.SPEAKING), phases)
        assertEquals(listOf(Turn.user("Take me to Rua Augusta"), Turn.assistant("On our way.")), h.engine.state.value.transcript)
        assertEquals(listOf(go), h.ran)
        assertEquals(TalkState.Phase.IDLE, h.engine.state.value.phase)
        assertNull(h.engine.state.value.message)
        assertEquals(1, h.focus.released)
        assertTrue(h.voice.said.isEmpty()) // the model speaks for itself
    }

    @Test
    fun `a live conversation that fails shows why, and the next one carries the history`() = runTest {
        val h = harness()
        h.engine.startLive { _, events ->
            events.heard("Hello")
            events.said("Hi.")
            "The OpenAI API key was rejected"
        }
        advanceUntilIdle()
        assertEquals("The OpenAI API key was rejected", h.engine.state.value.message)
        var seen: List<Turn>? = null
        h.engine.startLive { history, _ -> seen = history; null }
        advanceUntilIdle()
        assertEquals(listOf(Turn.user("Hello"), Turn.assistant("Hi.")), seen)
    }
}
