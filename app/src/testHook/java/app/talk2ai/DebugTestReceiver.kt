package app.talk2ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.Provider
import app.talk2ai.voice.WavFileInput
import app.talk2ai.talk.Heard
import app.talk2ai.settings.SpeechLanguage
import java.io.File
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Plays files/<wav> into the voice loop as if spoken, without opening any screen:
 * `adb shell am broadcast -f 32 -n app.talk2ai/.DebugTestReceiver --es wav q1.wav [--ez ondevice false]`
 * (`-f 32` reaches the app even before it was first opened).
 * `--es action stop|new` stops or resets the conversation instead.
 * `--es provider CHATGPT`, `--es model gpt-6-luna`, `--ez search false` change settings first;
 * with ChatGPT or Gemini, `--ez live true` sends the recording to its voice mode.
 * `--es action key` saves files/api.key as the API key and deletes the file. Copy the key in
 * through stdin (`run-as … sh -c 'cat > files/api.key' < file`), never on a command line:
 * logcat records adb command lines.
 */
class DebugTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = AppGraph.settings
        intent.getStringExtra("provider")?.let(Provider::byName)?.let { settings.setProvider(it); AppGraph.resetProvider() }
        intent.getStringExtra("model")?.let(AiModel::byId)?.let(settings::setModel)
        if (intent.hasExtra("search")) settings.setWebSearch(intent.getBooleanExtra("search", true))
        when (intent.getStringExtra("action")) {
            "liveReplay" -> {
                val pending = goAsync()
                MainScope().launch {
                    try {
                        val ok = withTimeoutOrNull(8_000L) { replayLive() }
                        pending.setResultCode(when (ok) { true -> 1; false -> 2; null -> 3 })
                    } finally {
                        pending.finish()
                    }
                }
                return
            }
            "stop" -> return AppGraph.engine.stop()
            "render" -> return renderFrames(context, intent)
            "paneTest" -> {
                val code = runCatching { checkCarControls(context) }
                    .onFailure { Log.e(TAG, "Pane check failed", it) }.getOrDefault(-1)
                setResultCode(code)
                return
            }
            "chooseProvider" -> {
                if (!context.packageName.endsWith(".debug")) return
                val choice = intent.getStringExtra("choice")?.let(Provider::byName) ?: return
                AppGraph.chooseProvider(choice)
                if (AppGraph.conversationProvider.value == choice && settings.provider.value == choice) setResultCode(1)
                return
            }
            "checkProvider" -> {
                if (!context.packageName.endsWith(".debug")) return
                val choice = intent.getStringExtra("choice")?.let(Provider::byName) ?: return
                if (AppGraph.conversationProvider.value == choice && settings.provider.value == choice) setResultCode(1)
                return
            }
            "memoryWrite", "memoryRead" -> {
                // Use a reserved test key in the disposable debug package only.
                if (!context.packageName.endsWith(".debug")) return
                val key = "test.persistence"
                val sample = "בדיקה 50"
                if (intent.getStringExtra("action") == "memoryWrite") {
                    if (key !in settings.facts.value && settings.saveFact(key, sample) == null) setResultCode(1)
                } else if (settings.facts.value[key] == sample && settings.about().contains(sample)) {
                    if (settings.saveFact(key, null) == null) setResultCode(2)
                }
                return
            }
            "preview" -> {
                val pending = goAsync()
                MainScope().launch(kotlinx.coroutines.Dispatchers.Default) {
                    try {
                        renderPreview(context)
                    } finally {
                        pending.finish()
                    }
                }
                return
            }
            "wakeTest" -> {
                val pending = goAsync()
                MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        app.talk2ai.wake.KeywordDetector(context).use { detector ->
                            val file = File(context.filesDir, "wake.wav")
                            val buffer = ByteArray(640)
                            var hit: app.talk2ai.wake.WakePhrase? = null
                            WavFileInput(file).open().use { stream ->
                                for (i in 0 until file.length() / 640 + 80) {
                                    hit = detector.accept(buffer, stream.read(buffer), true)
                                    if (hit != null) break
                                }
                            }
                            Log.i(TAG, "Offline wake detected=$hit")
                            pending.setResultCode(hit?.ordinal?.plus(1) ?: 0)
                        }
                    } finally {
                        pending.finish()
                    }
                }
                return
            }
            "new" -> return AppGraph.engine.newConversation()
            "key" -> return saveKey(keyProvider(intent), File(context.filesDir, KEY_FILE).let { f -> f.takeIf(File::exists)?.readText().also { f.delete() } })
            // For builds without run-as (staging). Send it through the device shell's stdin
            // (`adb shell 'read k; am broadcast … --es key "$k"' < keyfile`), so it isn't on adb's logged command line.
            "setkey" -> return saveKey(keyProvider(intent), intent.getStringExtra("key"))
            // `--es action music --es q "artist or song"`: plays it in YouTube Music, as the assistant would.
            "music" -> {
                val pending = goAsync()
                MainScope().launch {
                    val api = app.talk2ai.assistant.http.JsonApi()
                    val listener = android.content.ComponentName(context, app.talk2ai.assistant.slack.SlackReplyListener::class.java)
                    val player = app.talk2ai.actions.MusicPlayer(context, listener)
                    val song = app.talk2ai.actions.YouTubeMusicSearch(api).find(intent.getStringExtra("q").orEmpty())
                    val problem = if (song == null) "nothing found" else player.play(app.talk2ai.actions.YouTubeMusicSearch.watchLink(song))
                    Log.i(TAG, "Music: ${problem ?: "started"}")
                    pending.finish()
                }
                return
            }
        }
        val name = intent.getStringExtra("wav") ?: return
        // Private files (debug: written with run-as), else the app's external folder
        // (staging has no run-as; adb can push to /sdcard/Android/data/<package>/files).
        val file = listOfNotNull(context.filesDir, context.getExternalFilesDir(null))
            .map { File(it, File(name).name) }
            .firstOrNull(File::exists) ?: File(context.filesDir, File(name).name)
        if (!file.exists()) {
            Log.w(TAG, "Test file missing: ${file.name}")
            return
        }
        // Exercise the real local confirmation path with synthetic WAV input. No mic, AI or action.
        if (intent.getStringExtra("action") == "approvalReplay") {
            if (!context.packageName.endsWith(".debug") ||
                !android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return
            val primary = SpeechLanguage.byTag(intent.getStringExtra("primary")) ?: SpeechLanguage.ENGLISH
            val second = SpeechLanguage.byTag(intent.getStringExtra("second"))
            val listener = app.talk2ai.voice.SpeechListener(context, WavFileInput(file), { primary.locale },
                AppGraph.speechPacks, secondLanguage = { second?.locale },
                approvalCue = { app.talk2ai.voice.CueMask(it, 100) })
            val pending = goAsync()
            MainScope().launch {
                try {
                    val result = withTimeoutOrNull(app.talk2ai.voice.ConfirmationWindow.DEADLINE_MS) {
                        listener.confirm({}, {})
                    }
                    pending.setResultCode(when (result) {
                        is Heard.Speech -> when {
                            app.talk2ai.talk.RouteCheck.accepted(result.text) -> 1
                            result.text.trim().trimEnd('.', '!', '?').lowercase() in listOf("no", "нет", "לא") -> 2
                            else -> 3
                        }
                        Heard.Silence -> 4
                        is Heard.Failed -> 5
                        null -> 6
                    })
                } finally { pending.finish() }
            }
            return
        }
        // A real readback, followed by a synthetic confirmation. Never accept a destination
        // or a contact from adb, and never invoke an AI provider.
        if (intent.getStringExtra("action") == "routeTest") {
            if (!context.packageName.endsWith(".debug") || AppGraph.engine.state.value.active) return
            val car = AppGraph.car != null
            if (intent.getBooleanExtra("car", true) != car) {
                setResultCode(4)
                return
            }
            settings.setLanguage(SpeechLanguage.byTag(intent.getStringExtra("primary")) ?: SpeechLanguage.ENGLISH)
            settings.setSecondLanguage(null)
            settings.setAnswerLanguage(SpeechLanguage.byTag(intent.getStringExtra("prompt")) ?: SpeechLanguage.ENGLISH)
            val pending = goAsync()
            MainScope().launch {
                try {
                    val engine = AppGraph.engine
                    val mic = AppGraph.car?.takeIf { intent.getBooleanExtra("headUnitMic", false) }
                        ?.let { app.talk2ai.voice.CarMicInput(it) }
                    val listener = AppGraph.listener(if (mic == null) WavFileInput(file) else replayOnRecorder(mic, file))
                    engine.startLive(listener, requireFocus = car, live = replayRoute(mic ?: WavFileInput(file)))
                    val complete = withTimeoutOrNull(35_000) { engine.awaitIdle(); true } == true
                    if (!complete) engine.stop()
                    pending.setResultCode(when {
                        !complete -> 5
                        engine.state.value.message == "Navigation cancelled" -> 2
                        engine.state.value.message != null -> 3
                        else -> 1
                    })
                } finally {
                    pending.finish()
                }
            }
            return
        }
        // A synthetic recording only, no assistant, TTS, or logging the recognized words.
        if (intent.getStringExtra("action") == "recognize") {
            if (!context.packageName.endsWith(".debug")) return
            SpeechLanguage.byTag(intent.getStringExtra("primary"))?.let(settings::setLanguage)
            settings.setSecondLanguage(SpeechLanguage.byTag(intent.getStringExtra("second")))
            val expected = intent.getStringExtra("contains").orEmpty().split(",")
            val pending = goAsync()
            MainScope().launch {
                try {
                    val heard = AppGraph.listener(WavFileInput(file)).listen(false) {}
                    pending.setResultCode(when (heard) {
                        is Heard.Speech -> if (expected.all { heard.text.contains(it, true) }) 1 else 2
                        is Heard.Failed -> 3
                        Heard.Silence -> 4
                    })
                } finally {
                    pending.finish()
                }
            }
            return
        }
        val onDevice = intent.getBooleanExtra("ondevice", true)
        val engine = AppGraph.engine
        // `--ez live true`: native voice mode hears the recording instead.
        if (intent.hasExtra("live")) {
            val enabled = intent.getBooleanExtra("live", false)
            if (settings.provider.value == Provider.GEMINI) settings.setGeminiLive(enabled) else settings.setLiveVoice(enabled)
        }
        if (settings.usesLive(settings.provider.value)) {
            AppGraph.talk(WavFileInput(file))
        } else {
            engine.start(AppGraph.listener(WavFileInput(file), onDevice = { onDevice }))
        }
        // An unfinished broadcast keeps Android from freezing the app (and cutting its network)
        // while the conversation runs; nothing else keeps a background app awake here.
        val pending = goAsync()
        MainScope().launch {
            withTimeoutOrNull(HOLD_MS) { engine.state.first { !it.active } }
            pending.finish()
        }
    }

    /** `--es keyfor CHATGPT`: whose key it is; Claude by default. */
    private fun keyProvider(intent: Intent) = Provider.byName(intent.getStringExtra("keyfor")) ?: Provider.CLAUDE

    private fun saveKey(provider: Provider, raw: String?) {
        val key = raw?.trim()
        if (key.isNullOrEmpty()) {
            Log.w(TAG, "No key given")
            return
        }
        AppGraph.settings.setApiKey(provider, key)
        Log.i(TAG, "${provider.label} API key saved (${key.length} chars)")
    }

    private companion object {
        const val TAG = "DebugTestReceiver"
        const val FRAME_WIDTH = 1280
        const val FRAME_HEIGHT = 560
        const val FRAME_DPI = 200
        val FRAME_TIMES = listOf(0L, 300L)
        const val KEY_FILE = "api.key"
        const val HOLD_MS = 55_000L // under the 60 s background broadcast limit
    }

    /** Capture the actual renderer at 25 fps, with synthetic turns and no live connections. */
    private fun renderPreview(context: Context) {
        val dir = File(context.filesDir, "preview").apply { mkdirs() }
        val renderer = app.talk2ai.car.TalkRenderer()
        val bounds = android.graphics.Rect(0, 0, 960, 420)
        val image = androidx.core.graphics.createBitmap(bounds.width(), bounds.height())
        val canvas = android.graphics.Canvas(image)
        val turns = listOf(app.talk2ai.assistant.Turn.user("Отвези меня на דיזנגוף 50, תל אביב"),
            app.talk2ai.assistant.Turn.assistant("Едем по адресу דיזנגוף 50, תל אביב?"))
        repeat(210) { i ->
            val provider = when (i) {
                in 0..44 -> Provider.CLAUDE
                in 45..89 -> Provider.GEMINI
                in 90..164 -> Provider.CHATGPT
                else -> Provider.DOT
            }
            val phase = when (i) {
                in 0..44 -> app.talk2ai.talk.TalkState.Phase.LISTENING
                in 45..89 -> app.talk2ai.talk.TalkState.Phase.THINKING
                in 90..164 -> app.talk2ai.talk.TalkState.Phase.SPEAKING
                else -> app.talk2ai.talk.TalkState.Phase.LISTENING
            }
            val state = app.talk2ai.talk.TalkState(phase = phase, transcript = turns, followUp = i >= 165)
            renderer.draw(canvas, bounds, state, FRAME_DPI, provider, i * 40L)
            File(dir, "$i.jpg").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 97, it) }
        }
        image.recycle()
    }

    /** Draws the car screen for every assistant and phase into files/frames/ (`--es action render`). */
    private fun renderFrames(context: Context, intent: Intent) {
        val dir = File(context.filesDir, "frames").apply { mkdirs() }
        val renderer = app.talk2ai.car.TalkRenderer()
        val width = intent.getIntExtra("width", FRAME_WIDTH).coerceIn(320, 1920)
        val height = intent.getIntExtra("height", FRAME_HEIGHT).coerceIn(240, 1080)
        val bounds = android.graphics.Rect(0, 0, width, height)
        val answer = listOf(app.talk2ai.assistant.Turn.user("Take me to Rua Augusta"), app.talk2ai.assistant.Turn.assistant("Starting navigation to Rua Augusta 100, Lisboa."))
        Provider.entries.forEach { provider ->
            app.talk2ai.talk.TalkState.Phase.entries.forEach { phase ->
                FRAME_TIMES.forEach { time ->
                    val bitmap = androidx.core.graphics.createBitmap(width, height)
                    val state = app.talk2ai.talk.TalkState(phase = phase, transcript = if (phase == app.talk2ai.talk.TalkState.Phase.IDLE) emptyList() else answer)
                    renderer.draw(android.graphics.Canvas(bitmap), bounds, state, FRAME_DPI, provider, time)
                    File(dir, "${provider.name}-${phase.name}-$time.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
            }
        }
        Log.i(TAG, "Rendered frames into ${dir.path}")
    }
}
