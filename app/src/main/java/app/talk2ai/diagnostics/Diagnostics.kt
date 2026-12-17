package app.talk2ai.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal object Diagnostics {
    private lateinit var preferences: SharedPreferences
    private lateinit var journal: Journal
    private val recording = MutableStateFlow(false)
    val enabled = recording.asStateFlow()
    val writeFailed = MutableStateFlow(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Synchronized fun init(app: Context) {
        if (::journal.isInitialized) return
        preferences = app.getSharedPreferences("diagnostics", 0)
        val version = app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode
        journal = Journal(Segments(File(app.noBackupFilesDir, "diagnostics")), version,
            SystemClock::elapsedRealtime) { writeFailed.value = true }
        if (!preferences.getBoolean("enabled", true)) return
        recording.value = true
        Recorder.journal = journal
        Event.PROCESS_START("sdk" to Build.VERSION.SDK_INT)
        // Android records crashes, ANRs, force stops and memory kills even if the app dies mid-turn.
        scope.launch {
            val previous = runCatching {
                app.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull()
            }.getOrNull() ?: return@launch
            if (previous.timestamp > preferences.getLong("since", 0)) {
                Event.PREVIOUS_EXIT("reason" to previous.reason, "status" to previous.status,
                    "atMs" to previous.timestamp, "importance" to previous.importance)
            }
        }
    }

    fun setEnabled(value: Boolean) {
        preferences.edit {
            putBoolean("enabled", value)
            putLong("since", System.currentTimeMillis())
        }
        recording.value = value
        Recorder.journal = if (value) journal else null
        if (value) Event.LOG_RESUMED("sdk" to Build.VERSION.SDK_INT)
    }

    fun snapshot() = journal.snapshot()

    fun clear() {
        preferences.edit { putLong("since", System.currentTimeMillis()) }
        journal.clear()
        writeFailed.value = false
    }
}
