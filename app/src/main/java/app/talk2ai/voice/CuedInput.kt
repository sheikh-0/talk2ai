package app.talk2ai.voice

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper

/** A short cue once the first post-keyword recorder is open. */
class CuedInput(private val source: AudioInput) : AudioInput {
    private var first = true
    override fun open(): AudioStream = source.open().also {
        if (first) {
            first = false
            runCatching {
                val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 55)
                tone.startTone(ToneGenerator.TONE_PROP_BEEP, 100)
                Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 300)
            }
        }
    }
}
