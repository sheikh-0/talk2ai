package app.talk2ai.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.talk.Heard
import app.talk2ai.talk.Listener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/**
 * Records one utterance from [input] and turns it into text with Android's speech recognizer.
 * The audio is handed to the recognizer through a pipe (RecognizerIntent.EXTRA_AUDIO_SOURCE),
 * so it works the same for the car's microphone, the phone's and a test file. [Endpointer]
 * decides when the user has finished; the recognizer may also finish first.
 *
 * Never logs what was said.
 */
class SpeechListener(
    private val context: Context,
    private val input: AudioInput,
    private val language: () -> Locale,
    private val packs: SpeechPacks,
    /**
     * Google's on-device recognizer, when the phone has one. It also works while the app isn't
     * on screen (in the car); the default online recognizer refuses then (error 9).
     */
    private val onDevice: () -> Boolean = { true },
    /** Whether saying "over" ends the turn at once. */
    private val endWord: () -> Boolean = { false },
    private val secondLanguage: () -> Locale? = { null },
) : Listener {

    override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit): Heard {
        val primary = SpeechLanguage.forLocale(language())
        if (packs.status.value[primary]?.stage == SpeechPack.Stage.DOWNLOADING) return LANGUAGE_MISSING
        val other = secondLanguage()?.takeIf {
            android.os.Build.VERSION.SDK_INT >= 34 && it.language != primary.locale.language
        }
        var heard = recognize(followUp, onPartial, other)
        if (other != null && (heard == LANGUAGE_MISSING || heard == UNSUPPORTED)) {
            // A mixed request doesn't tell us which pack failed. Try the primary alone first.
            val missing = heard == LANGUAGE_MISSING
            if (missing && packs.status.value[primary]?.stage == SpeechPack.Stage.DOWNLOADING) return heard
            heard = recognize(followUp, onPartial, null)
            if (missing && heard !is Heard.Failed) {
                withContext(Dispatchers.Main) { packs.request(SpeechLanguage.forLocale(other)) }
            }
        }
        if (heard == LANGUAGE_MISSING) withContext(Dispatchers.Main) { packs.request(primary) }
        return heard
    }

    private suspend fun recognize(followUp: Boolean, onPartial: (String) -> Unit, other: Locale?): Heard = coroutineScope {
        val stream = try {
            withContext(Dispatchers.IO) { input.open() }
        } catch (e: MicrophoneException) {
            return@coroutineScope Heard.Failed(e.message ?: "Microphone unavailable")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Microphone failed to start", e)
            return@coroutineScope Heard.Failed("The microphone didn't start")
        }
        val (readSide, writeSide) = ParcelFileDescriptor.createPipe()
        val result = CompletableDeferred<Heard>()
        var recognizer: SpeechRecognizer? = null
        val intent = intent(readSide, other)
        val callbacks = Callbacks(result, onPartial, endWord())
        try {
            recognizer = withContext(Dispatchers.Main) {
                create().apply {
                    setRecognitionListener(callbacks)
                    startListening(intent)
                }
            }
            val config = Endpointer.Config(noSpeechTimeoutMs = if (followUp) FOLLOW_UP_TIMEOUT_MS else FIRST_TIMEOUT_MS)
            val pump = launch(Dispatchers.IO) {
                pump(stream, ParcelFileDescriptor.AutoCloseOutputStream(writeSide), Endpointer(config), result, recognizer, callbacks)
            }
            val heard = withTimeoutOrNull(OVERALL_TIMEOUT_MS) { result.await() }
            pump.cancel()
            heard ?: Heard.Failed("Speech recognition didn't respond")
        } finally {
            withContext(NonCancellable) {
                closeQuietly(stream)
                withContext(Dispatchers.Main) {
                    callbacks.dispose()
                    recognizer?.destroy()
                }
                closeQuietly(writeSide)
                closeQuietly(readSide)
            }
        }
    }

    private fun create(): SpeechRecognizer {
        val local = onDevice() && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        Log.d(TAG, "Recognizer: ${if (local) "on-device" else "default"}, ${language().toLanguageTag()}")
        return if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
    }

    /** Copies microphone audio into the recognizer's pipe until the endpointer or the recognizer ends it. */
    private suspend fun pump(
        stream: AudioStream,
        out: OutputStream,
        endpointer: Endpointer,
        result: CompletableDeferred<Heard>,
        recognizer: SpeechRecognizer,
        callbacks: Callbacks,
    ) = coroutineScope {
        val buffer = ByteArray(BUFFER_BYTES)
        var decision = Endpointer.Decision.CONTINUE
        try {
            while (isActive && !result.isCompleted && decision == Endpointer.Decision.CONTINUE) {
                val read = stream.read(buffer)
                if (read < 0) {
                    Log.d(TAG, "Microphone ended (dismissed in the car)")
                    result.complete(Heard.Silence)
                    break
                }
                out.write(buffer, 0, read)
                decision = endpointer.accept(buffer, read)
            }
        } catch (e: IOException) {
            Log.d(TAG, "Recognizer closed its audio: ${e.javaClass.simpleName}")
        } finally {
            closeQuietly(out) // end of audio: the recognizer's session ends with it
        }
        Log.d(TAG, "Endpointer: $decision")
        when (decision) {
            // Quiet speech can stay under the endpointer's level while the recognizer still
            // understood it (seen on the phone's own microphone): keep what it recognized.
            Endpointer.Decision.NO_SPEECH -> withContext(Dispatchers.Main) { callbacks.finishWithWhatWasHeard() }
            Endpointer.Decision.END_OF_SPEECH, Endpointer.Decision.TOO_LONG ->
                withContext(Dispatchers.Main) { recognizer.stopListening() }
            Endpointer.Decision.CONTINUE -> Unit
        }
    }

    private fun intent(audio: ParcelFileDescriptor, other: Locale?) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, language().toLanguageTag())
        if (android.os.Build.VERSION.SDK_INT >= 34 && other != null) {
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_QUICK_RESPONSE)
            putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                arrayListOf(language().toLanguageTag(), other.toLanguageTag()))
        }
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audio)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, AudioInput.SAMPLE_RATE)
        // Tested on a Pixel 9 Pro XL (2026-12): with audio from the app, a plain session's final
        // result comes back empty; a segmented one, which ends when the audio does, returns the text.
        putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
    }

    /** Recognizer callbacks, all on the main thread. */
    private class Callbacks(
        private val result: CompletableDeferred<Heard>,
        private val onPartial: (String) -> Unit,
        /** Finish as soon as the user says "over" (see [EndWord]). */
        private val endWord: Boolean,
    ) : RecognitionListener {
        private val segments = mutableListOf<String>()
        private var lastPartial: String? = null
        private val main = Handler(Looper.getMainLooper())

        private val pause = SpeechPause()
        private fun schedule(delay: Long) {
            main.removeCallbacks(pauseDone)
            main.postDelayed(pauseDone, delay)
        }

        fun dispose() {
            main.removeCallbacks(pauseDone)
            main.removeCallbacks(overDone)
        }

        private val pauseDone = Runnable {
            Log.d(TAG, "Pause after ${segments.size} segments: done")
            finish(null)
        }

        /** The user said "over": finish unless more words follow at once ("over the bridge"). */
        private val overDone = Runnable {
            Log.d(TAG, "End word: done")
            finish(null)
        }

        fun finishWithWhatWasHeard() = finish(null)

        /** Watches for the end word in everything recognized so far. */
        private fun checkEndWord(text: String) {
            main.removeCallbacks(overDone)
            if (endWord && EndWord.endsWith(text)) main.postDelayed(overDone, END_WORD_GRACE_MS)
        }

        override fun onResults(results: Bundle?) {
            val text = firstText(results)
            Log.d(TAG, "Results: ${text?.length ?: 0} chars, last partial ${lastPartial?.length ?: 0}")
            finish(text)
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            val text = firstText(segmentResults)
            Log.d(TAG, "Segment: ${text?.length ?: 0} chars")
            if (result.isCompleted || text == null) return
            schedule(pause.segment(text) ?: return)
            segments.add(text)
            lastPartial = null
            checkEndWord(segments.joinToString(" "))
        }

        override fun onEndOfSegmentedSession() {
            Log.d(TAG, "End of session: ${segments.size} segments, last partial ${lastPartial?.length ?: 0}")
            finish(null)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = firstText(partialResults)?.takeIf(String::isNotBlank) ?: return
            if (result.isCompleted) return
            schedule(pause.partial(text) ?: return)
            lastPartial = text
            val sofar = mergeSpeech(segments, text)
            onPartial(sofar)
            checkEndWord(sofar)
        }

        /** The final text, else what was recognized along the way: the final result can come back empty. */
        private fun finish(text: String?) {
            dispose()
            val heard = text?.takeIf(String::isNotBlank)
                ?: mergeSpeech(segments, lastPartial).takeIf(String::isNotBlank)
            result.complete(if (heard == null) Heard.Silence else Heard.Speech(heard))
        }

        override fun onError(error: Int) {
            dispose()
            Log.d(TAG, "Recognizer error $error")
            result.complete(heardFor(error))
        }

        override fun onReadyForSpeech(params: Bundle?) {
            Log.d(TAG, "Recognizer ready")
        }
        override fun onBeginningOfSpeech() {
            if (!result.isCompleted) pause.beginning()?.let(::schedule)
            Log.d(TAG, "Recognizer heard speech")
        }
        override fun onEndOfSpeech() {
            Log.d(TAG, "Recognizer end of speech")
        }
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        private fun firstText(bundle: Bundle?): String? =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
    }

    companion object {
        private const val TAG = "SpeechListener"
        private const val BUFFER_BYTES = 640 // 20 ms
        private const val FIRST_TIMEOUT_MS = 8_000L
        private const val FOLLOW_UP_TIMEOUT_MS = 7_000L
        private const val OVERALL_TIMEOUT_MS = 60_000L
        private const val END_WORD_GRACE_MS = 400L
        private val UNSUPPORTED = Heard.Failed("Speech recognition doesn't support this language")
        internal val LANGUAGE_MISSING = Heard.Failed("Speech pack unavailable. Check the download on your phone when parked.")

        /** What a recognizer error means for the conversation. */
        internal fun heardFor(error: Int): Heard = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard.Silence
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Heard.Failed("Allow the microphone in the Talk2AI phone app")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            -> Heard.Failed("Speech recognition needs a connection")
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> LANGUAGE_MISSING
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> UNSUPPORTED
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> Heard.Failed("Speech recognition is busy")
            else -> Heard.Failed("Speech recognition error $error")
        }

        private fun closeQuietly(closeable: java.io.Closeable) {
            try {
                closeable.close()
            } catch (_: IOException) {
                // already closed
            } catch (_: IllegalStateException) {
                // a recorder that was never started or already stopped
            }
        }
    }
}
