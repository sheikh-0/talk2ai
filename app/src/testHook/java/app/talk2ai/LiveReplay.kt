package app.talk2ai

import app.talk2ai.assistant.AssistantAction
import app.talk2ai.live.GeminiLiveConversation
import app.talk2ai.live.GeminiLiveProtocol
import app.talk2ai.live.GeminiWire
import app.talk2ai.live.obj
import app.talk2ai.live.str
import app.talk2ai.settings.GeminiVoice
import app.talk2ai.talk.LiveEvents
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.AudioStream
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonObject

/** No network or microphone. Drain real Android AudioTracks with short and long silent replies.
 * Mark synthetic mic frames captured during playback so a single echo leak fails the run.
 */
internal suspend fun replayLive(): Boolean {
    val phase = AtomicInteger(0)
    val replies = Channel<JsonObject>(Channel.UNLIMITED)
    val expected = listOf(120, 1_200, 300)
    var answered = 0
    var lastSent = 0
    var flushes = 0
    var closed = false
    val wire = object : GeminiWire {
        fun offer(json: String) { check(replies.trySend(GeminiLiveProtocol.parse(json)).isSuccess) }
        override suspend fun receive() = replies.receive()
        override fun close() { replies.close() }
        override fun send(message: JsonObject) {
            val realtime = checkNotNull(message.obj("realtimeInput"))
            if (realtime.str("audioStreamEnd") == "true") { flushes++; return }
            val tag = Base64.getDecoder().decode(realtime.obj("audio")!!.str("data"))[0].toInt()
            check(tag != -1)
            if (tag <= lastSent) return
            check(tag == lastSent + 1)
            lastSent = tag
            val data = Base64.getEncoder().encodeToString(ByteArray(48 * expected[tag - 1]))
            offer("""{"serverContent":{"inputTranscription":{"text":"question"}}}""")
            offer("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$data"}}]},"outputTranscription":{"text":"reply"}}}""")
            offer("""{"serverContent":{"turnComplete":true}}""")
        }
    }
    wire.offer("""{"setupComplete":{}}""")
    val events = object : LiveEvents {
        override fun listening() { phase.set(answered + 1) }
        override fun speaking() { phase.set(-1) }
        override fun thinking() {}
        override fun partial(text: String) {}
        override fun heard(text: String) {}
        override fun said(text: String) { answered++ }
        override suspend fun act(action: AssistantAction): String? = error("Unexpected action")
    }
    val session = GeminiLiveConversation(
        open = { wire },
        input = AudioInput {
            object : AudioStream {
                override fun read(buffer: ByteArray): Int {
                    buffer.fill(phase.get().toByte())
                    Thread.sleep(40)
                    return buffer.size
                }
                override fun close() { closed = true }
            }
        },
        voice = GeminiVoice.Zephyr, interrupt = false, instructions = { "" },
        followUp = { answered < expected.size }, blocked = { null }, onUsage = {},
    )
    return session.run(emptyList(), events) == null && closed && answered == expected.size && flushes == 1
}

/** Fake the network only. Wait for a real Live frame before returning a fixed public destination. */
internal fun replayRoute(mic: AudioInput): GeminiLiveConversation {
    val messages = Channel<JsonObject>(Channel.UNLIMITED)
    val wire = object : GeminiWire {
        private var requested = false
        override suspend fun receive() = messages.receive()
        override fun close() { messages.close() }
        override fun send(message: JsonObject) {
            if (requested || message.obj("realtimeInput")?.obj("audio") == null) return
            requested = true
            messages.trySend(GeminiLiveProtocol.parse(
                """{"toolCall":{"functionCalls":[{"id":"test","name":"navigate","args":{"destination":"Oceanário de Lisboa, Portugal"}}]}}""",
            ))
            messages.trySend(GeminiLiveProtocol.parse("""{"serverContent":{"turnComplete":true}}"""))
        }
    }
    messages.trySend(GeminiLiveProtocol.parse("""{"setupComplete":{}}"""))
    return GeminiLiveConversation(
        open = { wire }, input = mic, voice = GeminiVoice.Zephyr, interrupt = false,
        instructions = { "" }, followUp = { false }, blocked = { null }, onUsage = {},
    )
}

/** Exercise the projection recorder's timing, dismissal and close/reopen with synthetic audio.
 * Discard host samples before sending anything to the recognizer. */
internal fun replayOnRecorder(mic: AudioInput, file: java.io.File) = AudioInput {
    val wav = file.readBytes()
    val start = (12..wav.size - 8).first { String(wav, it, 4, Charsets.US_ASCII) == "data" } + 8
    val stream = mic.open()
    object : AudioStream by stream {
        var offset = start
        override fun read(buffer: ByteArray): Int {
            val count = stream.read(buffer)
            buffer.fill(0)
            if (count > 0) {
                val end = minOf(wav.size, offset + count)
                wav.copyInto(buffer, 0, offset, end)
                offset = end
            }
            return count
        }
    }
}
