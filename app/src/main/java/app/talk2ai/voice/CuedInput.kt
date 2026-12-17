package app.talk2ai.voice

import app.talk2ai.diagnostics.Event as Trace
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/** Cue the driver only once the keyword or confirmation recorder is open. */
class CuedInput(private val source: AudioInput) : AudioInput {
    private var first = true
    override fun open(): AudioStream {
        return cue(source.open())
    }

    internal fun cue(stream: AudioStream): AudioStream {
        if (!first) return stream
        first = false
        val played = runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 55)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 300)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, CUE_MS)
        }.getOrDefault(false)
        Trace.CUE("played" to played)
        return if (played) CueMask(stream, CUE_MS) else stream
    }

    private companion object { const val CUE_MS = 100 }
}

/** Drain during the beep. Keep any speech in the remainder of the same frame. */
internal class CueMask(private val source: AudioStream, cueMs: Int) : AudioStream by source {
    private var remaining = AudioInput.SAMPLE_RATE * 2 * cueMs / 1000
    override fun read(buffer: ByteArray): Int {
        val count = source.read(buffer)
        if (count > 0 && remaining > 0) {
            val mask = minOf(count, remaining)
            buffer.fill(0, 0, mask)
            remaining -= mask
        }
        return count
    }
}
