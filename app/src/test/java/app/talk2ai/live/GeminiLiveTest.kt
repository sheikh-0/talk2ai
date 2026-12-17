package app.talk2ai.live

import app.talk2ai.assistant.*
import app.talk2ai.settings.GeminiVoice
import app.talk2ai.talk.LiveEvents
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.AudioStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class GeminiLiveTest {
    private val ready = """{"setupComplete":{"sessionId":"abc"}}"""
    private val done = """{"serverContent":{"turnComplete":true}}"""
    private val route = """{"toolCall":{"functionCalls":[{"id":"a","name":"navigate","args":{"destination":"דיזנגוף 50, תל אביב"}}]}}"""
    private val speech = """{"serverContent":{"inputTranscription":{"text":"Отвези меня на דיזנגוף 50"}}}"""
    private val response = """{"serverContent":{"outputTranscription":{"text":"Хорошо."},"modelTurn":{"parts":[
        {"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQI="}},
        {"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AwQ="}}]}}}"""
    private val actions = mutableListOf<AssistantAction>()
    private val transcripts = mutableListOf<String>()
    private val sent = mutableListOf<JsonObject>()
    private val played = mutableListOf<Byte>()
    private var listenCount = 0
    private var follow = false
    private var opened = false
    private var closed = false
    private var outputsClosed = 0
    private var lastMessage = ""
    private val events = object : LiveEvents {
        override fun listening() { assertTrue(opened); listenCount++ }
        override fun speaking() {}
        override fun thinking() {}
        override fun partial(text: String) {}
        override fun heard(text: String) { transcripts += text }
        override fun said(text: String) { transcripts += text }
        override suspend fun act(action: AssistantAction): String? {
            assertEquals(done, lastMessage)
            actions += action
            return null
        }
    }

    private fun runSession(vararg frames: String, blocked: () -> String? = { null }): String? = runBlocking {
        val replay = ArrayDeque(frames.toList())
        val wire = object : GeminiWire {
            override suspend fun receive(): JsonObject {
                lastMessage = replay.removeFirstOrNull() ?: throw GeminiFailure("Lost connection")
                return GeminiLiveProtocol.parse(lastMessage)
            }
            override fun send(message: JsonObject) {
                if ("toolResponse" in message) sent += message
            }
            override fun close() { closed = true }
        }
        GeminiLiveConversation(
            open = { wire },
            input = AudioInput {
                assertEquals(ready, lastMessage)
                opened = true
                object : AudioStream {
                    override fun read(buffer: ByteArray) = 0
                    override fun close() {}
                }
            },
            instructions = { "Driver" }, voice = GeminiVoice.Kore, interrupt = true,
            followUp = { follow && listenCount == 1 }, blocked = blocked, onUsage = {},
            output = { object : VoiceOutput {
                override fun play(pcm: ByteArray) { played.addAll(pcm.toList()) }
                override suspend fun awaitPlayed() {}
                override fun close() { outputsClosed++ }
            } },
        ).run(emptyList(), events)
    }

    @Test fun diagnosticUsesOnlyAFixedRequestAndRequiresAudio() = runBlocking {
        suspend fun checkFrames(vararg frames: String): String {
            val replay = ArrayDeque(frames.toList())
            val wire = object : GeminiWire {
                override suspend fun receive() = GeminiLiveProtocol.parse(replay.removeFirst())
                override fun send(message: JsonObject) {
                    assertEquals("Say OK once.", message.obj("realtimeInput")!!.str("text"))
                }
                override fun close() { closed = true }
            }
            return checkGeminiLive({ wire }, GeminiVoice.Kore, true) {}
        }
        assertTrue(checkFrames(ready, response, done).contains("returned audio"))
        assertTrue(checkFrames(ready, done).contains("no audio"))
        assertEquals(GeminiLiveProtocol.FAILED, checkFrames(ready, route))
        assertTrue(closed)
    }

    @Test fun freeProjectSetupUsesOnlyAppToolsAndNativeVoice() {
        val setup = GeminiLiveProtocol.setup("My profile", GeminiVoice.Kore, true).getValue("setup").jsonObject
        assertEquals("models/gemini-4-live", setup.str("model"))
        assertTrue("My profile" in setup.toString())
        assertTrue("Kore" in setup.toString())
        assertTrue("AUDIO" in setup.toString())
        assertFalse("googleSearch" in setup.toString() || "googleMaps" in setup.toString())
        assertTrue("inputAudioTranscription" in setup && "outputAudioTranscription" in setup)
        val functions = setup.list("tools")!!.single().jsonObject
        assertEquals(setOf("functionDeclarations"), functions.keys)
        assertEquals(AssistantTools.ALL.map { it.name }, functions.list("functionDeclarations")!!.map { it.jsonObject.str("name") })
        assertTrue("NO_INTERRUPTION" in GeminiLiveProtocol.setup("", GeminiVoice.Zephyr, false).toString())
        assertFalse(AiModel.GEMINI_LIVE in AiModel.LIVE)
        assertFalse(AiModel.GEMINI_LIVE in AiModel.of(Provider.GEMINI))
    }

    @Test fun microphoneAudioKeepsTheOriginalSampleRate() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val frame = GeminiLiveProtocol.audio(pcm).obj("realtimeInput")!!.obj("audio")!!
        assertEquals("audio/pcm;rate=16000", frame.str("mimeType"))
        assertArrayEquals(pcm, Base64.getDecoder().decode(frame.str("data")))
    }

    @Test fun playsEveryPartAndCommitsOnlyTheFinishedTurn() {
        assertNull(runSession(ready, speech, response, done))
        assertEquals(listOf<Byte>(1,2,3,4), played)
        assertEquals(listOf("Отвези меня на דיזנגוף 50", "Хорошо."), transcripts)
        assertTrue(closed)
        assertEquals(1, outputsClosed)
    }

    @Test fun interruptedReplyIsDiscardedAndNextTurnSurvives() {
        assertNull(runSession(ready, speech, response, """{"serverContent":{"interrupted":true}}""", done, speech, response, done))
        assertEquals(2, outputsClosed)
        assertEquals(2, transcripts.size)
    }

    @Test fun waitForMoreInputDoesNotEndAnUnfinishedQuestion() {
        val more = """{"serverContent":{"turnComplete":true,"waitingForInput":true}}"""
        val rest = """{"serverContent":{"inputTranscription":{"text":" בבקשה"}}}"""
        assertNull(runSession(ready, speech, more, rest, response, done))
        assertTrue(transcripts.first().endsWith("50 בבקשה"))
        assertEquals(2, listenCount)
    }

    @Test fun intermediateCompletionDoesNotRunToolsOrClosePlayback() {
        val processing = """{"serverContent":{"turnComplete":true,"interactionStatus":"IN_PROGRESS"}}"""
        assertNull(runSession(ready, speech, route, response, processing, response, done))
        assertEquals(8, played.size)
        assertEquals(1, actions.size)
        assertEquals(1, outputsClosed)
    }

    @Test fun followUpStartsOnlyAfterOutputIsClosedAndKeepsBothTurns() {
        follow = true
        assertNull(runSession(ready, speech, response, done, speech, response, done))
        assertEquals(2, listenCount)
        assertEquals(2, outputsClosed)
        assertEquals(4, transcripts.size)
    }

    @Test fun vadProtectsTheFirstSyllableAndAllowsPauses() {
        val config = GeminiLiveProtocol.setup("", GeminiVoice.Kore, false).obj("setup")!!
            .obj("realtimeInputConfig")!!.obj("automaticActivityDetection")!!
        assertEquals("END_SENSITIVITY_LOW", config.str("endOfSpeechSensitivity"))
        assertTrue(config.str("prefixPaddingMs")!!.toInt() >= 200)
        assertTrue(config.str("silenceDurationMs")!!.toInt() >= 900)
    }

    @Test fun aSingleEmptyNoiseTurnDoesNotEndListening() {
        assertNull(runSession(ready, done, speech, response, done))
        assertEquals(2, transcripts.size)
        assertTrue(actions.isEmpty())
    }

    @Test fun bothInputLanguagesAndExplicitReplyPreferenceReachLive() {
        val prompt = AssistantPrompt.system(java.time.LocalDate.now(), "Russian", false,
            live = true, secondLanguageName = "Ukrainian", answerLanguageName = "French")
        assertTrue("Russian and Ukrainian" in prompt)
        assertTrue("always reply in French" in prompt)
        assertFalse("reply in the language the user speaks" in prompt)
    }

    @Test fun pendingToolsRequireSuccessfulCompletion() {
        assertEquals("Lost connection", runSession(ready, speech, route))
        assertTrue(actions.isEmpty())
        assertNull(runSession(ready, speech, route, """{"toolCallCancellation":{"ids":["a"]}}""", done, speech, response, done))
        assertTrue(actions.isEmpty())
        assertNull(runSession(ready, speech, route, done))
        assertEquals(listOf(AssistantAction.Navigate("דיזנגוף 50, תל אביב")), actions)
        val ack = sent.last().obj("toolResponse")!!.list("functionResponses")!!.single().jsonObject
        assertEquals("a", ack.str("id"))
        assertEquals("navigate", ack.str("name"))
    }

    @Test fun duplicateAndParallelActionsFailClosed() {
        assertNotNull(runSession(ready, route, route, done))
        assertNotNull(runSession(ready, """{"toolCall":{"functionCalls":[{},{}]}}""", done))
        assertTrue(actions.isEmpty())
    }

    @Test fun memoryRequiresCompletedTurnAndKeepsOriginalScript() {
        val save = """{"toolCall":{"functionCalls":[{"id":"b","name":"remember","args":{"fact":"work=דיזנגוף 50"}}]}}"""
        assertNull(runSession(ready, speech, save, response, done))
        assertEquals(listOf(AssistantAction.Remember("work", "דיזנגוף 50")), actions)
    }

    @Test fun failedSetupDoesNotRecordOrFallBack() {
        assertNotNull(runSession("""{}"""))
        assertFalse(opened)
        assertTrue(closed)
        assertEquals(GeminiLiveProtocol.QUOTA, GeminiLiveProtocol.problem(429))
        assertEquals(GeminiLiveProtocol.QUOTA, GeminiLiveProtocol.problem(1008, "quota exhausted"))
        assertEquals(GeminiLiveProtocol.REJECTED, GeminiLiveProtocol.problem(403))
    }

    @Test fun budgetGuardIsCheckedBeforeConnectingAndBeforeActions() {
        assertEquals("limit", runSession(ready) { "limit" })
        assertFalse(opened)
        var calls = 0
        assertEquals("limit", runSession(ready, route, done) { if (calls++ > 0) "limit" else null })
        assertTrue(actions.isEmpty())
    }

    @Test fun mixedTokenEstimateUsesAudioAndTextPrices() {
        val info = GeminiLiveProtocol.parse("""{"promptTokenCount":1000,"responseTokenCount":300,
            "promptTokensDetails":[{"modality":"TEXT","tokenCount":400}],"responseTokensDetails":[{"modality":"TEXT","tokenCount":100}]}""")
        val usage = GeminiLiveProtocol.usage(info)!!
        assertEquals(AiModel.GEMINI_LIVE, usage.model)
        assertEquals(0.00495, usage.costUsd, 0.0000001)
    }
}
