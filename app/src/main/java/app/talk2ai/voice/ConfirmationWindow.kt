package app.talk2ai.voice

import app.talk2ai.settings.SpeechLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Short approvals have one budget across microphone startup, recognition and retries. */
internal object ConfirmationWindow {
    const val DEADLINE_MS = 5_500L
    const val DRAIN_MS = 1_200L
    const val AFTER_WORD_MS = 700L
    val endpoint = Endpointer.Config(
        noSpeechTimeoutMs = 3_200L, endSilenceMs = 740L, minSpeechMs = 60L,
        calibrationMs = 120L, maxUtteranceMs = 3_200L, maxSessionMs = 4_000L,
    )

    fun hints(language: SpeechLanguage) = when (language) {
        SpeechLanguage.ENGLISH -> listOf("yes", "no")
        SpeechLanguage.RUSSIAN -> listOf("да", "нет")
        SpeechLanguage.HEBREW -> listOf("כן", "לא")
        SpeechLanguage.UKRAINIAN -> listOf("так", "ні")
        SpeechLanguage.GERMAN -> listOf("ja", "nein")
        SpeechLanguage.FRENCH -> listOf("oui", "non")
        SpeechLanguage.PORTUGUESE -> listOf("sim", "não")
        SpeechLanguage.SPANISH -> listOf("sí", "no")
    }

    /** A blocking car microphone can ignore thread interruption. Drop late handles and release them. */
    suspend fun open(input: AudioInput): AudioStream = suspendCancellableCoroutine { continuation ->
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            if (!continuation.isActive) return@dispatch
            try {
                val stream = input.open()
                continuation.resume(stream) { _, late, _ -> closeAsync(late) }
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }
    }

    /** Stop waiting even if the host stalls mid-read. The caller closes the recorder on exit. */
    suspend fun read(stream: AudioStream, buffer: ByteArray): Int = suspendCancellableCoroutine { continuation ->
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            if (!continuation.isActive) return@dispatch
            try {
                continuation.resume(stream.read(buffer))
            } catch (e: Exception) {
                continuation.resumeWithException(e)
            }
        }
    }

    fun closeAsync(stream: AudioStream) {
        Dispatchers.IO.dispatch(EmptyCoroutineContext) { runCatching { stream.close() } }
    }
}
