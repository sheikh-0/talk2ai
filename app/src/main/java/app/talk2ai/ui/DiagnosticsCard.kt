package app.talk2ai.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.talk2ai.R
import app.talk2ai.diagnostics.Diagnostics
import app.talk2ai.diagnostics.Event
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DiagnosticsCard() {
    val context = LocalContext.current
    val enabled by Diagnostics.enabled.collectAsStateWithLifecycle()
    val failed by Diagnostics.writeFailed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun perform(success: String, failure: String, block: () -> Unit) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                status = success
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = failure
            } finally {
                busy = false
            }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) perform("Log saved.", "Couldn’t save the log. Try a different folder.") {
            val bytes = Diagnostics.snapshot()
            checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
        }
    }
    SectionCard(title = "Diagnostics", icon = R.drawable.ic_display) {
        SwitchRow("Record events", "Keep recent activity, timings and error codes on this phone (up to 4 MiB). " +
            "No audio, conversation text, addresses or keys. An authorized ADB computer can read the log.",
            enabled) {
            Diagnostics.setEnabled(it)
            status = if (it) "Recording resumed." else "Paused. Existing events are kept until cleared."
        }
        Caption("While parked, mark a problem to flag this time in the log. Save a copy if you need to share it.")
        if (failed) Caption("Some events could not be saved. Check free space.", color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = enabled && !busy, onClick = {
                Event.MARK()
                status = "Marked at " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            }) { Text("Mark issue") }
            OutlinedButton(enabled = !busy, onClick = {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                try {
                    save.launch("Talk2AI-$stamp.jsonl")
                } catch (_: android.content.ActivityNotFoundException) {
                    status = "No file picker available. Use ADB to read the log."
                }
            }) { Text("Save log") }
        }
        if (status.isNotEmpty()) Caption(status)
        TextButton(enabled = !busy, onClick = { confirm = true }) { Text("Clear log") }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Clear this phone’s diagnostic log?") },
        text = { Text("Saved copies and your assistant settings will stay unchanged.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            perform("Log cleared.", "Couldn’t clear the log.", Diagnostics::clear)
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}
