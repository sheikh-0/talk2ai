package app.talk2ai.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import app.talk2ai.talk.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reads replies aloud with the phone's text-to-speech engine. While Android Auto is connected,
 * the phone's audio plays through the car's speakers.
 */
class Speaker(private val context: Context, private val language: () -> Locale) : Voice {

    private var engine: CompletableDeferred<TextToSpeech?>? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val nextId = AtomicInteger()

    override suspend fun say(text: String) {
        val tts = ready() ?: return
        val chunks = SpokenText.chunks(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (chunks.isEmpty()) return
        val result = withContext(Dispatchers.Main) {
            val status = tts.setLanguage(language())
            if (status < TextToSpeech.LANG_AVAILABLE) Log.w(TAG, "No voice installed for ${language().toLanguageTag()}")
            var last: CompletableDeferred<Boolean>? = null
            chunks.forEachIndexed { i, chunk ->
                val id = "u${nextId.incrementAndGet()}"
                last = CompletableDeferred<Boolean>().also { pending[id] = it }
                tts.speak(chunk, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
            }
            last
        }
        try {
            result?.await()
        } catch (e: CancellationException) {
            withContext(Dispatchers.Main) { tts.stop() }
            throw e
        }
    }

    private suspend fun ready(): TextToSpeech? = withContext(Dispatchers.Main) {
        val current = engine ?: CompletableDeferred<TextToSpeech?>().also { deferred ->
            engine = deferred
            var created: TextToSpeech? = null
            created = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    created?.setAudioAttributes(ATTRIBUTES)
                    created?.setOnUtteranceProgressListener(Progress())
                    deferred.complete(created)
                } else {
                    Log.w(TAG, "Text-to-speech failed to start: $status")
                    engine = null // try again next time
                    deferred.complete(null)
                }
            }
        }
        current
    }.await()

    private inner class Progress : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) = finish(utteranceId, true)
        override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId, false)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finish(utteranceId, false)
        override fun onError(utteranceId: String?, errorCode: Int) {
            Log.w(TAG, "Text-to-speech error $errorCode")
            finish(utteranceId, false)
        }

        private fun finish(id: String?, done: Boolean) {
            id?.let(pending::remove)?.complete(done)
        }
    }

    private companion object {
        const val TAG = "Speaker"
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }
}
