package app.talk2ai.voice

import app.talk2ai.diagnostics.Event as Trace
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
import kotlinx.coroutines.delay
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
    private val onLanguage: (SpeechLanguage) -> Unit = {},
    private val secondLanguage: () -> Locale? = { null },
    private val promptLanguage: () -> Locale = language,
    private val approvalCue: (AudioStream) -> AudioStream = { CuedInput(input).cue(it) },
) : Listener {

    override suspend fun listen(followUp: Boolean, onPartial: (String) -> Unit) =
        capture(followUp, onPartial, null)

    override suspend fun confirm(onOpen: () -> Unit, onPartial: (String) -> Unit) =
        capture(true, onPartial, onOpen)

    private suspend fun capture(
        followUp: Boolean, onPartial: (String) -> Unit, onOpen: (() -> Unit)?,
    ): Heard {
        val confirmation = onOpen != null
        val primary = SpeechLanguage.forLocale(if (confirmation) promptLanguage() else language())
        val other = if (confirmation) {
            confirmationAlternate(primary, SpeechLanguage.forLocale(language()), secondLanguage()?.let(SpeechLanguage::forLocale))
        } else secondLanguage()?.let(SpeechLanguage::forLocale)?.takeUnless { it == primary }
        fun unavailable(lang: SpeechLanguage) = when (packs.status.value[lang]?.stage) {
            SpeechPack.Stage.DOWNLOADING, SpeechPack.Stage.UNSUPPORTED -> true
            else -> false
        }
        Trace.LISTEN("confirmation" to confirmation, "followUp" to followUp, "language" to primary, "second" to other)
        if (unavailable(primary)) Trace.PACK_MISSING("language" to primary)
        val first = if (unavailable(primary)) other?.takeUnless(::unavailable) ?: return LANGUAGE_MISSING else primary
        val alternate = other?.takeUnless {
            it == first || unavailable(it) || (!confirmation && android.os.Build.VERSION.SDK_INT < 34)
        }
        var owned: AudioStream? = null
        try {
            // Store ownership before dispatching back, even if Stop arrives during open().
            if (confirmation) {
                owned = ConfirmationWindow.open(input)
                owned = approvalCue(requireNotNull(owned))
            } else withContext(Dispatchers.IO) { owned = input.open() }
            onOpen?.invoke()
            val session = Recognition(RetryAudio(requireNotNull(owned)), followUp, onPartial, confirmation)
            return if (confirmation) session.approval(first, alternate) else session.utterance(first, alternate)
        } catch (e: MicrophoneException) {
            Trace.MIC_ERROR("error" to e)
            return Heard.Failed(e.message ?: "Microphone unavailable")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            Trace.RECOGNIZER_ERROR("error" to e)
            Log.w(TAG, "Speech capture failed: ${e.javaClass.simpleName}")
            return Heard.Failed("Couldn't start speech recognition")
        } finally {
            if (confirmation) owned?.let(ConfirmationWindow::closeAsync) else owned?.let(::closeQuietly)
        }
    }

    /** All attempts share the same recording and at most one service reconnect. */
    private inner class Recognition(
        private val stream: RetryAudio,
        private val followUp: Boolean,
        private val onPartial: (String) -> Unit,
        private val confirmation: Boolean,
    ) {
        private var reconnect = true

        private suspend fun attempt(lang: SpeechLanguage, second: SpeechLanguage? = null): Heard {
            val result = recognize(stream, followUp, onPartial, lang, second, confirmation)
            // Android can report BUSY or DISCONNECTED while the previous recognizer
            // is unbinding. Retry once per utterance, only with the entire prefix.
            if (result != SERVICE_BUSY || !reconnect || !stream.rewind()) return result
            Trace.RECOGNIZER_RETRY("busy" to true, "language" to lang)
            reconnect = false
            delay(300)
            return recognize(stream, followUp, onPartial, lang, second, confirmation)
        }

        // A short answer may need a second decoder. Never replay an explicit refusal.
        suspend fun approval(first: SpeechLanguage, alternate: SpeechLanguage?): Heard {
            val heard = attempt(first)
            val retry = heard == Heard.Silence || heard.packError() ||
                (heard is Heard.Speech && app.talk2ai.talk.RouteCheck.tryOtherLanguage(heard.text))
            if (alternate != null && retry && stream.rewind()) {
                Trace.RECOGNIZER_RETRY("alternate" to alternate, "confirmation" to true)
                delay(100)
                val otherResult = attempt(alternate)
                if (otherResult == LANGUAGE_MISSING) packs.request(alternate)
                return if (otherResult.packError()) heard else otherResult
            }
            if (heard == LANGUAGE_MISSING) packs.request(first)
            return heard
        }

        suspend fun utterance(first: SpeechLanguage, alternate: SpeechLanguage?): Heard {
            var heard = attempt(first, alternate)
            if (alternate != null && heard.packError() && stream.rewind()) {
                Trace.RECOGNIZER_RETRY("primary" to first)
                val missing = heard == LANGUAGE_MISSING
                delay(150)
                heard = attempt(first)
                if (heard.packError() && stream.rewind()) {
                    Trace.RECOGNIZER_RETRY("alternate" to alternate)
                    val needPrimary = heard == LANGUAGE_MISSING
                    // Starting a model download concurrently can disconnect the replacement.
                    delay(150)
                    heard = attempt(alternate)
                    if (needPrimary) packs.request(first)
                    if (heard == LANGUAGE_MISSING) packs.request(alternate)
                    return heard
                }
                if (missing && heard !is Heard.Failed) packs.request(alternate)
            }
            if (heard == LANGUAGE_MISSING) packs.request(first)
            return heard
        }
    }

    private fun Heard.packError() = this == LANGUAGE_MISSING || this == UNSUPPORTED

    private suspend fun recognize(
        stream: AudioStream, followUp: Boolean, onPartial: (String) -> Unit,
        primary: SpeechLanguage, other: SpeechLanguage?, confirmation: Boolean,
    ): Heard = coroutineScope {
        val (readSide, writeSide) = ParcelFileDescriptor.createPipe()
        val result = CompletableDeferred<Heard>()
        var recognizer: SpeechRecognizer? = null
        val intent = intent(readSide, primary, other)
        if (confirmation) {
            val words = listOfNotNull(primary, other).flatMap(ConfirmationWindow::hints).distinct()
            intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words))
        }
        val turn = TurnLanguage(primary, other)
        val callbacks = Callbacks(result, onPartial, !confirmation && endWord(), turn, confirmation)
        try {
            withContext(Dispatchers.Main) {
                val client = create(primary, other, confirmation)
                recognizer = client
                client.setRecognitionListener(callbacks)
                client.startListening(intent)
            }
            val config = if (confirmation) ConfirmationWindow.endpoint else Endpointer.Config(noSpeechTimeoutMs = if (followUp) FOLLOW_UP_TIMEOUT_MS else FIRST_TIMEOUT_MS)
            val pump = launch(Dispatchers.IO) {
                pump(stream, ParcelFileDescriptor.AutoCloseOutputStream(writeSide), Endpointer(config), result, callbacks)
            }
            val heard = if (confirmation) result.await() else withTimeoutOrNull(OVERALL_TIMEOUT_MS) { result.await() }
            pump.cancel()
            val language = if (!confirmation && heard is Heard.Speech) turn.resolve(heard.text) else null
            Trace.RECOGNITION_END("timeout" to (heard == null), "silence" to (heard == Heard.Silence),
                "failed" to (heard is Heard.Failed), "chars" to (heard as? Heard.Speech)?.text?.length,
                "language" to language)
            if (language != null) onLanguage(language)
            heard ?: Heard.Failed("Speech recognition didn't respond")
        } finally {
            withContext(NonCancellable) {
                withContext(Dispatchers.Main) {
                    result.cancel()
                    callbacks.dispose()
                    recognizer?.destroy()
                }
                closeQuietly(writeSide)
                closeQuietly(readSide)
            }
        }
    }

    private fun create(primary: SpeechLanguage, other: SpeechLanguage?, confirmation: Boolean): SpeechRecognizer {
        val local = onDevice() && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        Trace.RECOGNIZER_START("language" to primary, "other" to other, "confirmation" to confirmation,
            "onDevice" to local)
        Log.d(TAG, "Recognizer: ${if (local) "on-device" else "default"}, ${primary.tag}")
        return if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
    }

    /** Copies microphone audio into the recognizer's pipe until the endpointer or the recognizer ends it. */
    private suspend fun pump(
        stream: AudioStream,
        out: OutputStream,
        endpointer: Endpointer,
        result: CompletableDeferred<Heard>,
        callbacks: Callbacks,
    ) = coroutineScope {
        val buffer = ByteArray(BUFFER_BYTES)
        var decision = Endpointer.Decision.CONTINUE
        try {
            while (isActive && !result.isCompleted && !callbacks.endAudio && decision == Endpointer.Decision.CONTINUE) {
                val read = if (callbacks.confirmation) ConfirmationWindow.read(stream, buffer) else stream.read(buffer)
                if (read < 0) {
                    Trace.MIC_CLOSED("ended" to true)
                    Log.d(TAG, "Microphone ended (dismissed in the car)")
                    result.complete(Heard.Silence)
                    break
                }
                if (read == 0) { delay(10); continue }
                if (!isActive || result.isCompleted) break
                out.write(buffer, 0, read)
                decision = endpointer.accept(buffer, read, callbacks.hasWords)
            }
        } catch (e: IOException) {
            Log.d(TAG, "Recognizer closed its audio: ${e.javaClass.simpleName}")
        } finally {
            Trace.ENDPOINT("decision" to decision, "hasWords" to callbacks.hasWords)
            closeQuietly(out) // end of audio: the recognizer's session ends with it
        }
        Log.d(TAG, "Endpointer: $decision")
        // A segmented session ends at pipe EOF. A second stopListening() races the final
        // segment (Pixel ERROR_CLIENT). Give the decoder time to drain, even on quiet audio.
        val drain = if (callbacks.confirmation) ConfirmationWindow.DRAIN_MS else 2_000L
        if (isActive && !result.isCompleted && withTimeoutOrNull(drain) { result.await() } == null) {
            withContext(Dispatchers.Main) { callbacks.finishWithWhatWasHeard() }
        }
    }

    private fun intent(audio: ParcelFileDescriptor, primary: SpeechLanguage, other: SpeechLanguage?) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary.tag)
            if (android.os.Build.VERSION.SDK_INT >= 34 && other != null) {
                val allowed = arrayListOf(primary.tag, other.tag)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, allowed)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, allowed)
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
        private val turn: TurnLanguage,
        val confirmation: Boolean,
    ) : RecognitionListener {
        @Volatile var endAudio = false
            private set
        // A provisional word asks the decoder to finalize. It can never authorize an action.
        private val flushApproval = Runnable { endAudio = true }
        @Volatile var hasWords = false
            private set

        @androidx.annotation.RequiresApi(34)
        override fun onLanguageDetection(results: Bundle) {
            if (result.isCompleted) return
            val tag = results.getString(SpeechRecognizer.DETECTED_LANGUAGE) ?: return
            val confidence = results.getInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL)
            Trace.LANGUAGE_DETECTION("language" to SpeechLanguage.byTag(tag), "confidence" to confidence)
            turn.detect(tag, confidence >= SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT)
        }

        private var confirmed = ""
        private var segmentCount = 0
        private var lastPartial: String? = null
        private val main = Handler(Looper.getMainLooper())

        private val pause = SpeechPause()
        private fun schedule(delay: Long) {
            main.removeCallbacks(pauseDone)
            main.postDelayed(pauseDone, delay)
        }

        fun dispose() {
            main.removeCallbacks(pauseDone)
            main.removeCallbacks(flushApproval)
            main.removeCallbacks(overDone)
        }

        private val pauseDone = Runnable {
            Trace.SPEECH_PAUSE("segments" to segmentCount)
            Log.d(TAG, "Pause after $segmentCount segments: done")
            finish(null)
        }

        /** The user said "over": finish unless more words follow at once ("over the bridge"). */
        private val overDone = Runnable {
            Trace.END_WORD()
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
            Trace.SPEECH_RESULT("chars" to (text?.length ?: 0), "partial" to (lastPartial?.length ?: 0))
            Log.d(TAG, "Results: ${text?.length ?: 0} chars, last partial ${lastPartial?.length ?: 0}")
            finish(text)
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            val text = firstText(segmentResults)
            Trace.SEGMENT("chars" to (text?.length ?: 0))
            Log.d(TAG, "Segment: ${text?.length ?: 0} chars")
            if (result.isCompleted || text == null) return
            val timeout = pause.segment(text) ?: return
            main.removeCallbacks(flushApproval)
            schedule(if (confirmation) ConfirmationWindow.AFTER_WORD_MS else timeout)
            hasWords = true
            segmentCount++
            confirmed = mergeSpeech(listOf(confirmed), text)
            onPartial(confirmed)
            lastPartial = null
            checkEndWord(confirmed)
        }

        override fun onEndOfSegmentedSession() {
            Log.d(TAG, "End of session: $segmentCount segments, last partial ${lastPartial?.length ?: 0}")
            finish(null)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = firstText(partialResults)?.takeIf(String::isNotBlank) ?: return
            if (result.isCompleted) return
            val timeout = pause.partial(text) ?: return
            if (confirmation) {
                main.removeCallbacks(pauseDone)
                main.removeCallbacks(flushApproval)
                main.postDelayed(flushApproval, ConfirmationWindow.AFTER_WORD_MS)
            } else schedule(timeout)
            if (!hasWords) Trace.FIRST_PARTIAL("chars" to text.length)
            hasWords = true
            lastPartial = text
            val sofar = mergeSpeech(listOf(confirmed), text)
            onPartial(sofar)
            checkEndWord(sofar)
        }

        /** The final text, else what was recognized along the way: the final result can come back empty. */
        private fun finish(text: String?) {
            dispose()
            // Never promote a tentative "yes" (or discard an unfinished correction) into consent.
            if (confirmation && text.isNullOrBlank() && lastPartial != null) {
                result.complete(if (denied()) Heard.Speech("no") else Heard.Silence)
                return
            }
            val heard = mergeSpeech(listOf(confirmed), text?.takeIf(String::isNotBlank) ?: lastPartial)
                .takeIf(String::isNotBlank)
            result.complete(if (heard == null) Heard.Silence else Heard.Speech(heard))
        }

        private fun denied() = lastPartial?.let(app.talk2ai.talk.RouteCheck::declined) == true

        override fun onError(error: Int) {
            dispose()
            if (confirmation && denied()) {
                result.complete(Heard.Speech("no"))
                return
            }
            Trace.RECOGNIZER_ERROR("code" to error)
            Log.d(TAG, "Recognizer error $error")
            if (confirmed.isNotEmpty() && lastPartial == null && (error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) finish(null)
            else result.complete(heardFor(error))
        }

        override fun onReadyForSpeech(params: Bundle?) {
            Trace.RECOGNIZER_READY()
            Log.d(TAG, "Recognizer ready")
        }
        override fun onBeginningOfSpeech() {
            if (!result.isCompleted && !confirmation) pause.beginning()?.let(::schedule)
            Trace.SPEECH_START()
            Log.d(TAG, "Recognizer heard speech")
        }
        override fun onEndOfSpeech() {
            Trace.SPEECH_END()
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
        private val SERVICE_BUSY = Heard.Failed("Speech recognition is busy. Please try again.")
        private val UNSUPPORTED = Heard.Failed("Speech recognition doesn't support this language")
        internal val LANGUAGE_MISSING = Heard.Failed("Speech pack unavailable. Check the download on your phone when parked.")

        /** What a recognizer error means for the conversation. */
        internal fun heardFor(error: Int): Heard = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Heard.Silence
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Heard.Failed("Allow the microphone in the Talk2AI phone app")
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                Heard.Failed("Speech recognition needs a connection")
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> LANGUAGE_MISSING
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> UNSUPPORTED
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> SERVICE_BUSY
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

/** A short English "yes" often misses language detection. Always pair it with the readback language. */
internal fun confirmationAlternate(
    prompt: SpeechLanguage, primary: SpeechLanguage, second: SpeechLanguage?,
): SpeechLanguage? = when {
    prompt != SpeechLanguage.ENGLISH -> SpeechLanguage.ENGLISH
    primary != prompt -> primary
    else -> second?.takeUnless { it == prompt }
}
