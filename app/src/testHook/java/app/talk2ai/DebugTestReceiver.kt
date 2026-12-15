package app.talk2ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.Provider
import app.talk2ai.voice.WavFileInput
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
            "stop" -> return AppGraph.engine.stop()
            "render" -> return renderFrames(context, intent)
            "paneTest" -> {
                val layout = app.talk2ai.car.StatusPane {}
                val code = runCatching {
                    for (api in listOf(1, 4, 7)) for (provider in Provider.entries) {
                        for (phase in app.talk2ai.talk.TalkState.Phase.entries) {
                            val state = app.talk2ai.talk.TalkState(phase, partial = "private")
                            val pane = layout.build(api, state, provider, app.talk2ai.car.CarStatus(true)).pane
                            check(pane.rows.single().texts.single().toString().contains(provider.label))
                            check((pane.image ?: pane.rows.single().image) != null)
                            check(pane.actions.single().title.toString() == if (state.active) "Stop" else "Talk")
                        }
                    }
                    60
                }.onFailure { Log.e(TAG, "Pane check failed", it) }.getOrDefault(-1)
                setResultCode(code)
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
