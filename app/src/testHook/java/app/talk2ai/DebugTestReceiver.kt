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
 * `--es provider CHATGPT`, `--es model gpt-6-luna`, `--ez search false` change settings first.
 * `--es action key` saves files/api.key as the API key and deletes the file. Copy the key in
 * through stdin (`run-as … sh -c 'cat > files/api.key' < file`), never on a command line:
 * logcat records adb command lines.
 */
class DebugTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = AppGraph.settings
        intent.getStringExtra("provider")?.let(Provider::byName)?.let(settings::setProvider)
        intent.getStringExtra("model")?.let(AiModel::byId)?.let(settings::setModel)
        if (intent.hasExtra("search")) settings.setWebSearch(intent.getBooleanExtra("search", true))
        when (intent.getStringExtra("action")) {
            "stop" -> return AppGraph.engine.stop()
            "new" -> return AppGraph.engine.newConversation()
            "key" -> return saveKey(keyProvider(intent), File(context.filesDir, KEY_FILE).let { f -> f.takeIf(File::exists)?.readText().also { f.delete() } })
            // For builds without run-as (staging). Send it through the device shell's stdin
            // (`adb shell 'read k; am broadcast … --es key "$k"' < keyfile`), so it isn't on adb's logged command line.
            "setkey" -> return saveKey(keyProvider(intent), intent.getStringExtra("key"))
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
        engine.start(AppGraph.listener(WavFileInput(file), onDevice = { onDevice }))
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
        const val KEY_FILE = "api.key"
        const val HOLD_MS = 55_000L // under the 60 s background broadcast limit
    }
}
