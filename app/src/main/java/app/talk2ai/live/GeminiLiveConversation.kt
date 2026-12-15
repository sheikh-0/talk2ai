package app.talk2ai.live

import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.AssistantTools
import app.talk2ai.assistant.TokenUsage
import app.talk2ai.assistant.Turn
import app.talk2ai.settings.GeminiVoice
import app.talk2ai.talk.LiveConversation
import app.talk2ai.talk.LiveEvents
import app.talk2ai.talk.TalkEngine
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.AudioStream
import app.talk2ai.voice.MicrophoneException
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.time.TimeSource

/** One bounded, bidirectional native audio session. Only the recorder runs off the engine thread. */
internal class GeminiLiveConversation(
    private val open: (JsonObject) -> GeminiWire,
    private val input: AudioInput,
    private val instructions: suspend (List<Turn>) -> String,
    private val voice: GeminiVoice,
    private val interrupt: Boolean,
    private val followUp: () -> Boolean,
    private val blocked: () -> String?,
    private val onUsage: (TokenUsage) -> Unit,
    private val output: () -> VoiceOutput = ::LiveAudioOut,
) : LiveConversation {
    @Volatile private var muted = false

    override suspend fun run(history: List<Turn>, events: LiveEvents): String? {
        return try {
            blocked()?.let { return it }
            val setup = GeminiLiveProtocol.setup(instructions(history), voice, interrupt)
            open(setup).use { wire ->
                val ready = withTimeoutOrNull(12_000) { wire.receive() }
                    ?: return "Gemini Live connection timed out."
                if (ready.obj("setupComplete") == null) return GeminiLiveProtocol.FAILED
                currentCoroutineContext().ensureActive()
                coroutineScope {
                    val started = CompletableDeferred<Unit>()
                    val mic = launch(Dispatchers.IO) {
                        input.open().use { stream ->
                            started.complete(Unit)
                            pump(stream, wire)
                        }
                    }
                    try {
                        started.await()
                        Session(wire, events).converse()
                    } finally {
                        mic.cancel()
                    }
                }
            }
        } catch (e: GeminiFailure) {
            e.problem
        } catch (e: MicrophoneException) {
            e.message ?: "Microphone unavailable"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            GeminiLiveProtocol.FAILED
        }
    }

    private suspend fun pump(stream: AudioStream, wire: GeminiWire) {
        // Native input is already mono PCM16 at 16 kHz. Send 40 ms frames, including silence for VAD.
        val bytes = ByteArray(1280)
        while (currentCoroutineContext().isActive) {
            val n = stream.read(bytes)
            currentCoroutineContext().ensureActive()
            if (n < 0) throw GeminiFailure("Microphone stopped.")
            if (n == 0) { delay(10); continue }
            if (!muted) wire.send(GeminiLiveProtocol.audio(if (n == bytes.size) bytes else bytes.copyOf(n)))
        }
    }

    private inner class Session(private val wire: GeminiWire, private val events: LiveEvents) {
        private var player: VoiceOutput? = null
        private val question = StringBuilder()
        private val answer = StringBuilder()
        private var pending: AssistantAction? = null
        private val seen = mutableSetOf<String>()
        private var interrupted = false
        private var completed = false
        private var waiting = false
        private val start = TimeSource.Monotonic.markNow()
        private var deadline = 12_000L
        private fun now() = start.elapsedNow().inWholeMilliseconds

        private fun reset() {
            player?.close()
            player = null
            pending = null
            muted = false
            waiting = false
            question.clear()
            answer.clear()
            deadline = now() + 8_000
            events.listening()
        }

        suspend fun converse(): String? {
            events.listening()
            try {
                while (currentCoroutineContext().isActive) {
                    val message = withTimeoutOrNull(deadline - now()) { wire.receive() }
                        ?: return when {
                            waiting -> "Gemini Live took too long to answer."
                            completed -> null
                            else -> TalkEngine.MSG_NOTHING_HEARD
                        }
                    currentCoroutineContext().ensureActive()
                    message.obj("usageMetadata")?.let(GeminiLiveProtocol::usage)?.let(onUsage)
                    val content = message.obj("serverContent")
                    if (content?.flag("interrupted") == true || "toolCallCancellation" in message) {
                        if (!interrupted) reset()
                        interrupted = true
                    }
                    val activity = message.obj("voiceActivity")?.str("type")
                    if (activity == "ACTIVITY_START") begin()
                    if (activity == "ACTIVITY_END" && player == null) events.thinking()
                    content?.obj("inputTranscription")?.let { speech ->
                        val delta = speech.str("text").orEmpty()
                        if (delta.isNotEmpty()) {
                            begin()
                            question.append(delta)
                            if (player == null) events.partial(question.toString())
                        }
                        if (speech.flag("finished") && player == null) events.thinking()
                    }
                    if (interrupted) {
                        // Gemini closes an interrupted turn with a separate turnComplete.
                        if (content?.flag("turnComplete") == true) interrupted = false
                        continue
                    }
                    message.obj("toolCall")?.let { queue(it) }
                    if (content == null) continue
                    content.obj("outputTranscription")?.str("text")?.let { answer.append(it) }
                    val chunks = GeminiLiveProtocol.audioParts(content)
                    val starting = player == null && chunks.isNotEmpty()
                    if (chunks.isNotEmpty()) {
                        if (player == null) {
                            muted = !interrupt
                            player = output()
                            events.speaking()
                        }
                        waiting = true
                        deadline = now() + 60_000
                        chunks.forEach { player!!.play(it) }
                    }
                    if (player != null && answer.isNotBlank() && ("outputTranscription" in content || starting)) {
                        events.previewAnswer(answer.toString())
                    }
                    if (!content.flag("turnComplete")) continue
                    player?.awaitPlayed()
                    currentCoroutineContext().ensureActive()
                    val action = pending
                    if (action != null) {
                        blocked()?.let { return it }
                        events.act(action)?.let { return it }
                        if (action is AssistantAction.Navigate || action is AssistantAction.Forget) return null
                    }
                    if (player == null && action == null) return "Gemini Live returned no audio. Please try again."
                    if (question.isNotBlank() && answer.isNotBlank()) {
                        events.heard(question.toString().trim())
                        events.said(answer.toString().trim())
                    }
                    completed = true
                    if (action is AssistantAction.PlayMusic || !followUp()) return null
                    blocked()?.let { return it }
                    if (muted) delay(240)
                    reset()
                }
                return null
            } finally {
                player?.close()
            }
        }

        private fun begin() {
            if (!waiting) {
                waiting = true
                deadline = now() + 60_000
            }
        }

        /** Acknowledge receipt to unblock generation. No side effects before an uninterrupted turnComplete. */
        private fun queue(tool: JsonObject) {
            val call = tool.list("functionCalls")?.singleOrNull()?.jsonObject
            val id = call?.str("id")
            val name = call?.str("name")
            if (call == null || id.isNullOrBlank() || name == null || pending != null || !seen.add(id)) {
                throw GeminiFailure("Please ask for one action at a time.")
            }
            pending = AssistantTools.action(name, call.obj("args"))
                ?: throw GeminiFailure("I couldn't understand that action.")
            begin()
            if (player == null) events.thinking()
            wire.send(GeminiLiveProtocol.acknowledge(id, name))
        }
    }
}
