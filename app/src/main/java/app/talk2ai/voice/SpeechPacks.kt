package app.talk2ai.voice

import app.talk2ai.diagnostics.Event as Trace
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import app.talk2ai.settings.SpeechLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class SpeechPack(val language: SpeechLanguage, val stage: Stage, val percent: Int? = null) {
    enum class Stage { REQUESTING, DOWNLOADING, QUEUED, REQUESTED, READY, FAILED, UNSUPPORTED }

    val label: String get() = language.label + " speech · " + when (stage) {
        Stage.REQUESTING -> "Requesting…"
        Stage.DOWNLOADING -> "Downloading $percent%"
        Stage.QUEUED -> "Queued by Android"
        Stage.REQUESTED -> "Requested"
        Stage.READY -> "Ready"
        Stage.FAILED -> "Download failed"
        Stage.UNSUPPORTED -> "Unavailable on this phone"
    }

    val retryable get() = stage == Stage.FAILED || stage == Stage.REQUESTED || stage == Stage.QUEUED
}

/** Main-thread requests outlive the audio session. Only the recognizer knows the real progress. */
class SpeechPacks(private val app: Context) {
    private val states = MutableStateFlow<Map<SpeechLanguage, SpeechPack>>(emptyMap())
    val status = states.asStateFlow()
    private val active = mutableMapOf<SpeechLanguage, Request>()
    private val main = Handler(Looper.getMainLooper())

    fun request(language: SpeechLanguage) {
        if (language in active) return
        val request = Request(language)
        active[language] = request
        request.start()
    }

    private inner class Request(val language: SpeechLanguage, val retry: Boolean = true) {
        // Never attach EXTRA_AUDIO_SOURCE. The mic pipe is closed before Android parcels this intent.
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.tag)
        }
        var recognizer: SpeechRecognizer? = null
        val timeout = Runnable { finish(SpeechPack.Stage.REQUESTED) }

        fun start() = guarded {
            update(SpeechPack.Stage.REQUESTING)
            val client = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(app))
                SpeechRecognizer.createOnDeviceSpeechRecognizer(app) else SpeechRecognizer.createSpeechRecognizer(app)
            recognizer = client
            main.postDelayed(timeout, TIMEOUT_MS)
            if (Build.VERSION.SDK_INT >= 34) withProgress(client) else withoutProgress(client)
        }

        @RequiresApi(34)
        private fun withProgress(client: SpeechRecognizer) {
            client.triggerModelDownload(intent, app.mainExecutor, object : ModelDownloadListener {
                override fun onProgress(completedPercent: Int) = guarded {
                    update(SpeechPack.Stage.DOWNLOADING, completedPercent.coerceIn(0, 100))
                    main.removeCallbacks(timeout)
                    main.postDelayed(timeout, TIMEOUT_MS)
                }
                override fun onSuccess() = finish(SpeechPack.Stage.READY)
                override fun onScheduled() = finish(SpeechPack.Stage.QUEUED)
                override fun onError(error: Int) = guarded {
                    Trace.PACK_ERROR("language" to language, "code" to error, "canRetry" to retry)
                    Log.d(TAG, "Speech pack ${language.tag} error $error")
                    when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                            // A pack request made just after a failed listen can hit the same
                            // unbinding service. Replace the client once, ignoring stale callbacks.
                            if (retry) {
                                val replacement = Request(language, retry = false)
                                active[language] = replacement
                                main.removeCallbacks(timeout)
                                main.postDelayed({ replacement.start() }, 500L)
                                recognizer?.destroy()
                            } else finish(SpeechPack.Stage.FAILED)
                        }
                        SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS -> withoutProgress(client)
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> finish(SpeechPack.Stage.UNSUPPORTED)
                        else -> finish(SpeechPack.Stage.FAILED)
                    }
                }
            })
        }

        // API 33 and providers without download events. Queue a support check behind the request
        // before releasing the recognizer. Never claim completion without evidence.
        private fun withoutProgress(client: SpeechRecognizer) {
            client.triggerModelDownload(intent)
            client.checkRecognitionSupport(intent, app.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    fun matches(tag: String) = Locale.forLanguageTag(tag) == language.locale
                    finish(when {
                        support.installedOnDeviceLanguages.any(::matches) -> SpeechPack.Stage.READY
                        support.pendingOnDeviceLanguages.any(::matches) -> SpeechPack.Stage.QUEUED
                        else -> SpeechPack.Stage.REQUESTED
                    })
                }
                override fun onError(error: Int) = finish(SpeechPack.Stage.REQUESTED)
            })
        }

        private fun guarded(block: () -> Unit) {
            if (active[language] !== this) return
            try {
                block()
            } catch (e: RuntimeException) {
                Trace.PACK_ERROR("language" to language, "error" to e)
                Log.w(TAG, "Speech pack request failed: ${e.javaClass.simpleName}")
                finish(SpeechPack.Stage.FAILED)
            }
        }

        private fun update(stage: SpeechPack.Stage, percent: Int? = null) {
            Trace.PACK_STATE("language" to language, "stage" to stage, "percent" to percent)
            states.value += language to SpeechPack(language, stage, percent)
        }

        private fun finish(stage: SpeechPack.Stage) {
            if (active[language] !== this) return
            active.remove(language)
            main.removeCallbacks(timeout)
            update(stage)
            Log.d(TAG, "Speech pack ${language.tag}: $stage")
            recognizer?.destroy()
        }
    }

    private companion object {
        const val TAG = "Talk2AI"
        const val TIMEOUT_MS = 120_000L
    }
}
