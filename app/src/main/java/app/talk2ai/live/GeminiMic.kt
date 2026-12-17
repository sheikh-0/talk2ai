package app.talk2ai.live

import kotlinx.serialization.json.JsonObject

/**
 * Keep draining the recorder during playback, but discard even a read that straddles the
 * transition. A single stream-end flushes Gemini's cached audio during a long mute.
 * Never hold this lock across the blocking microphone read.
 */
internal class GeminiMic(private val send: (JsonObject) -> Unit) {
    private var generation = 0L
    private var paused = false
    private var discardedBytes = 0
    private var flushed = false

    @Synchronized fun beforeRead() = generation

    @Synchronized fun pause() {
        if (paused) return
        paused = true
        generation++
        discardedBytes = 0
        flushed = false
    }

    @Synchronized fun resume() {
        if (!paused) return
        paused = false
        generation++
    }

    @Synchronized fun accept(ticket: Long, bytes: ByteArray, n: Int) {
        if (paused) {
            discardedBytes += n
            if (!flushed && discardedBytes >= 32_000) { // one second, PCM16 mono at 16 kHz
                send(GeminiLiveProtocol.streamEnd)
                flushed = true
            }
        } else if (ticket == generation) {
            send(GeminiLiveProtocol.audio(if (n == bytes.size) bytes else bytes.copyOf(n)))
        }
    }
}
