package app.talk2ai.voice

import app.talk2ai.diagnostics.Event as Trace
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import app.talk2ai.talk.Focus

/**
 * Holds exclusive audio focus for a whole conversation: music pauses while the user and the
 * assistant talk, and resumes afterwards. The car's microphone requires focus before recording.
 */
class AudioFocus(context: Context) : Focus {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null

    @Synchronized
    override fun acquire(onLost: () -> Unit): Boolean {
        release()
        val newRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(ATTRIBUTES)
            .setOnAudioFocusChangeListener { change ->
                Trace.FOCUS_CHANGE("change" to change)
                // A phone call or another assistant took over: end the conversation.
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
            }
            .build()
        val granted = audioManager?.requestAudioFocus(newRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        Trace.FOCUS("granted" to granted)
        if (granted) request = newRequest else Log.w(TAG, "Audio focus refused; music keeps playing")
        return granted
    }

    @Synchronized
    override fun release() {
        request?.let {
            Trace.FOCUS_RELEASE()
            audioManager?.abandonAudioFocusRequest(it)
        }
        request = null
    }

    private companion object {
        const val TAG = "AudioFocus"
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
