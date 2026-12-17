package app.talk2ai.voice

import app.talk2ai.diagnostics.Event as Trace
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
        speak(text, strict = false)
    }

    override suspend fun readBack(text: String) = speak(text, strict = true)

    private suspend fun speak(text: String, strict: Boolean): Boolean {
        Trace.SPEAK("readback" to strict, "chars" to text.length)
        val spoken = speakParts(text, strict)
        Trace.SPEAK_END("ok" to spoken)
        return spoken
    }

    private suspend fun speakParts(text: String, strict: Boolean): Boolean {
        val tts = kotlinx.coroutines.withTimeoutOrNull(5_000L) { ready() } ?: return false
        for (part in SpokenText.parts(text, language())) {
            if (tts.setLanguage(part.locale) < TextToSpeech.LANG_AVAILABLE) {
                Trace.VOICE_UNAVAILABLE("language" to app.talk2ai.settings.SpeechLanguage.forLocale(part.locale))
                if (strict) return false
                tts.setLanguage(language())
            }
            for (chunk in SpokenText.chunks(part.text, TextToSpeech.getMaxSpeechInputLength() - 1)) {
                val id = "u${nextId.incrementAndGet()}"
                val result = CompletableDeferred<Boolean>()
                pending[id] = result
                try {
                    if (tts.speak(chunk, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) return false
                    if (kotlinx.coroutines.withTimeoutOrNull(90_000L) { result.await() } != true) {
                        tts.stop()
                        return false
                    }
                } catch (e: CancellationException) {
                    tts.stop()
                    throw e
                } finally {
                    pending.remove(id)
                }
            }
        }
        return text.isNotBlank()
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
            Trace.VOICE_ERROR("code" to errorCode)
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
