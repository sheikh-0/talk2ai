package app.talk2ai.live

import app.talk2ai.diagnostics.Event as Trace
import android.os.SystemClock
import android.util.Log
import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.TokenUsage
import app.talk2ai.assistant.Turn
import app.talk2ai.talk.LiveConversation
import app.talk2ai.talk.LiveEvents
import app.talk2ai.talk.TalkEngine
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.AudioStream
import app.talk2ai.voice.MicrophoneException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * ChatGPT's voice mode: the microphone streams to OpenAI's Realtime API, which answers in its own
 * voice. One session per conversation; it ends when the user goes quiet, after navigation or
 * music starts, or when stopped. The microphone is muted while the model speaks, so its voice
 * from the car speakers can't interrupt it; a tap on the circle stops it.
 * Logs what happens, never what is said.
 */
class RealtimeConversation(
    private val client: OkHttpClient,
    private val key: String,
    private val model: AiModel,
    /** The system instructions, given the conversation so far. */
    private val instructions: suspend (List<Turn>) -> String,
    private val input: AudioInput,
    private val followUp: () -> Boolean,
    /** Answers a question from the web, for the look_up tool; null when it can't. */
    private val lookUp: suspend (String) -> String?,
    /** Why the conversation may not go on (the monthly limit), or null. */
    private val blocked: () -> String?,
    private val onUsage: (TokenUsage) -> Unit,
    private val searchEnabled: () -> Boolean = { true },
) : LiveConversation {

    private sealed interface Message {
        class Event(val text: String) : Message
        class Opened : Message
        class Closed(val problem: String?) : Message
    }

    private val messages = Channel<Message>(Channel.UNLIMITED)

    @Volatile
    private var muted = false

    override suspend fun run(history: List<Turn>, events: LiveEvents): String? = coroutineScope {
        Trace.LIVE_OPEN("model" to model)
        val prompt = async { instructions(history) }
        val socket = client.newWebSocket(
            Request.Builder().url(RealtimeProtocol.URL + model.id).header("Authorization", "Bearer $key").build(),
            Listener(),
        )
        val out = LiveAudioOut()
        var mic: Job? = null
        try {
            when (val first = withTimeoutOrNull(CONNECT_MS) { messages.receive() }) {
                is Message.Opened -> Unit
                is Message.Closed -> return@coroutineScope first.problem ?: MSG_UNREACHABLE
                else -> return@coroutineScope MSG_UNREACHABLE
            }
            Trace.LIVE_CONNECTED("model" to model)
            Log.d(TAG, "Live: connected, ${model.id}")
            if (!socket.send(RealtimeProtocol.sessionUpdate(prompt.await(), searchEnabled()).toString())) return@coroutineScope MSG_FAILED
            val ready = withTimeoutOrNull(CONNECT_MS) {
                var ready = false
                while (!ready) {
                    when (val message = messages.receive()) {
                        is Message.Closed -> return@withTimeoutOrNull false
                        is Message.Event -> when (RealtimeProtocol.parse(message.text, model)) {
                            LiveEvent.Ready -> ready = true
                            is LiveEvent.Failed -> return@withTimeoutOrNull false
                            else -> Unit
                        }
                        else -> Unit
                    }
                }
                true
            }
            Trace.LIVE_READY("ok" to (ready == true))
            if (ready != true) return@coroutineScope MSG_FAILED
            val stream = try {
                input.open()
            } catch (e: MicrophoneException) {
                return@coroutineScope e.message
            }
            mic = launch(Dispatchers.IO) { pump(stream, socket) }
            Talk(socket, out, events).run()
        } finally {
            Trace.LIVE_CLOSED()
            prompt.cancel()
            mic?.cancel()
            socket.close(NORMAL_CLOSURE, null)
            out.close()
        }
    }

    /** One conversation's turn-taking, driven by the server's events. */
    private inner class Talk(
        private val socket: WebSocket,
        private val out: LiveAudioOut,
        private val events: LiveEvents,
    ) {
        private var deadline: Long? = SystemClock.elapsedRealtime() + FIRST_TIMEOUT_MS
        private var heardAnything = false
        private var partial = ""
        private var speaking = false
        private var waiting = false
        private val turns = LiveTurns(events)
        private var pendingSaid: String? = null
        private val calls = LiveCalls()
        private var endAfterReply = false
        private var outcome: String? = null

        /** Returns why the conversation ended, when it's worth saying. */
        suspend fun run(): String? {
            events.listening()
            while (true) {
                val message = next() ?: return finishQuietly()
                val event = when (message) {
                    is Message.Closed -> return message.problem
                    is Message.Opened -> continue
                    is Message.Event -> RealtimeProtocol.parse(message.text, model)
                }
                handle(event)?.let { return it.ifEmpty { null } }
            }
        }

        /** The next message, or null when the user has been quiet too long. */
        private suspend fun next(): Message? {
            val until = deadline ?: return messages.receive()
            val left = until - SystemClock.elapsedRealtime()
            return if (left <= 0) null else withTimeoutOrNull(left) { messages.receive() }
        }

        private fun finishQuietly(): String? {
            Trace.LIVE_TIMEOUT("waiting" to waiting, "speaking" to speaking)
            Log.d(TAG, "Live: quiet, ending")
            if (speaking || waiting) return MSG_FAILED
            return if (heardAnything) null else TalkEngine.MSG_NOTHING_HEARD
        }

        /** Handles one event; returns non-null to end the conversation ("" ends it without a message). */
        private suspend fun handle(event: LiveEvent): String? {
            when (event) {
                LiveEvent.SpeechStarted -> {
                    Trace.LIVE_INPUT("start" to true)
                    deadline = SystemClock.elapsedRealtime() + 60_000L
                    waiting = true
                    calls.newTurn()
                    heardAnything = true
                    partial = ""
                    pendingSaid = null
                    events.listening()
                }
                is LiveEvent.SpeechStopped -> {
                    Trace.LIVE_INPUT("start" to false)
                    turns.stopped(event.id)
                    deadline = SystemClock.elapsedRealtime() + 45_000L
                    events.thinking()
                }
                is LiveEvent.HeardPartial -> {
                    partial += event.delta
                    events.partial(partial)
                }
                is LiveEvent.Heard -> turns.heard(event)
                is LiveEvent.Audio -> {
                    if (!speaking) {
                        Trace.LIVE_OUTPUT()
                        speaking = true
                        muted = true
                        events.speaking()
                    }
                    out.play(event.pcm)
                }
                is LiveEvent.Said -> {
                    pendingSaid = event.text
                    if (speaking) events.previewAnswer(event.text)
                }
                is LiveEvent.Call, LiveEvent.Ready -> Unit
                is LiveEvent.ResponseDone -> return responseDone(event)
                is LiveEvent.Failed -> {
                    // Most errors concern one request and the session goes on; some end it.
                    Trace.LIVE_ERROR()
                    Log.w(TAG, "Live: error")
                    if (event.code in FATAL) return errorMessage(event.code)
                }
                LiveEvent.Ignored -> Unit
            }
            return null
        }

        private suspend fun responseDone(done: LiveEvent.ResponseDone): String? {
            Trace.LIVE_COMPLETE("completed" to (done.status == "completed"), "tools" to done.calls.size)
            done.usage?.let(onUsage)
            if (done.status != "completed") return MSG_FAILED
            if (done.calls.isNotEmpty()) {
                if (!calls.accept(done)) return MSG_FAILED
                muted = true
                pendingSaid = null
                for (call in done.calls) {
                    currentCoroutineContext().ensureActive()
                    blocked()?.let { return it }
                    val result = result(call)
                    // Close the live mic before local approval. A queued handoff has no success result yet.
                    if (call.needsLocalReview() && endAfterReply) {
                        out.awaitPlayed()
                        return outcome ?: ""
                    }
                    if (!socket.send(RealtimeProtocol.functionOutput(call.callId, result).toString())) return MSG_FAILED
                }
                blocked()?.let { return it }
                if (!socket.send(RealtimeProtocol.responseCreate().toString())) return MSG_FAILED
                deadline = SystemClock.elapsedRealtime() + 45_000L
                return null
            }
            out.awaitPlayed()
            speaking = false
            pendingSaid?.let(turns::answered)
            pendingSaid = null
            waiting = false
            blocked()?.let { return it }
            if (endAfterReply) return outcome ?: ""
            if (!followUp()) return ""
            delay(ECHO_TAIL_MS) // the last words still ringing in the car
            muted = false
            events.listening()
            deadline = SystemClock.elapsedRealtime() + FOLLOW_UP_TIMEOUT_MS
            return null
        }

        /** Runs a tool call; returns what the model is told. */
        private suspend fun result(call: LiveEvent.Call): String {
            if (call.name == RealtimeProtocol.LOOK_UP) {
                if (!searchEnabled()) return "Web search is off. Do not retry."
                val question = (call.arguments?.get("question") as? JsonPrimitive)?.contentOrNull
                Log.d(TAG, "Live: looking something up")
                return question?.let { lookUp(it) } ?: "The lookup failed; say you couldn't find out."
            }
            val action = RealtimeProtocol.action(call) ?: return "Unknown tool."
            val problem = events.act(action)
            if (!action.isSetting || action is app.talk2ai.assistant.AssistantAction.Forget) {
                // Navigation or music takes over: confirm briefly and end.
                endAfterReply = true
                outcome = problem
            }
            if (call.needsLocalReview()) return "Awaiting local review."
            return problem?.let { "It failed: $it. Tell the user in one short sentence." }
                ?: "Done. Confirm in a few words, in the user's language."
        }

    }

    /** Streams the microphone to the model in 100 ms pieces, at 24 kHz, except while muted. */
    private suspend fun pump(stream: AudioStream, socket: WebSocket) {
        val resampler = Resampler(AudioInput.SAMPLE_RATE, RealtimeProtocol.SAMPLE_RATE)
        val buffer = ByteArray(READ_BYTES)
        val batch = ByteArrayOutputStream()
        try {
            while (currentCoroutineContext().isActive) {
                val read = stream.read(buffer)
                if (read < 0) {
                    Log.d(TAG, "Live: microphone ended (dismissed in the car)")
                    messages.trySend(Message.Closed(null))
                    break
                }
                if (muted) {
                    batch.reset()
                    continue
                }
                batch.write(resampler.process(buffer, read))
                if (batch.size() >= SEND_BYTES) {
                    socket.send(RealtimeProtocol.append(batch.toByteArray()).toString())
                    batch.reset()
                }
            }
        } catch (e: IOException) {
            messages.trySend(Message.Closed(MSG_FAILED))
            Log.d(TAG, "Live: microphone failed: ${e.javaClass.simpleName}")
        } finally {
            stream.close()
        }
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            messages.trySend(Message.Opened())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            messages.trySend(Message.Event(text))
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            Trace.LIVE_CLOSING("code" to code)
            Log.d(TAG, "Live: server closed ($code)")
            messages.trySend(Message.Closed(if (code == NORMAL_CLOSURE) null else MSG_FAILED))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Trace.LIVE_ERROR("status" to response?.code, "error" to t)
            Log.w(TAG, "Live: connection failed: ${response?.code ?: t.javaClass.simpleName}")
            messages.trySend(Message.Closed(connectMessage(response?.code)))
        }
    }

    companion object {
        private const val TAG = "Talk2AI"
        private const val NORMAL_CLOSURE = 1000
        private const val CONNECT_MS = 10_000L
        private const val FIRST_TIMEOUT_MS = 10_000L
        private const val FOLLOW_UP_TIMEOUT_MS = 8_000L
        private const val ECHO_TAIL_MS = 300L
        private const val READ_BYTES = 640 // 20 ms at 16 kHz
        private const val SEND_BYTES = 4_800 // 100 ms at 24 kHz
        private val FATAL = setOf("invalid_api_key", "insufficient_quota", "rate_limit_exceeded", "model_not_found", "session_expired")
        const val MSG_UNREACHABLE = "Can't reach ChatGPT's voice mode. Check the phone's connection"
        const val MSG_FAILED = "ChatGPT's voice mode stopped working"

        /** Why the connection failed, from the HTTP status of the handshake. */
        internal fun connectMessage(status: Int?): String = when (status) {
            401, 403 -> "The OpenAI API key was rejected"
            429 -> "ChatGPT's rate limit or credit was reached"
            null -> MSG_UNREACHABLE
            else -> MSG_FAILED
        }

        /** What an error event means for the user. */
        internal fun errorMessage(code: String?): String = when (code) {
            "invalid_api_key" -> "The OpenAI API key was rejected"
            "insufficient_quota" -> "The OpenAI account is out of credit"
            "rate_limit_exceeded" -> "ChatGPT's rate limit was reached. Try again in a minute"
            "model_not_found" -> "This OpenAI account can't use the voice model"
            else -> MSG_FAILED
        }
    }
}
