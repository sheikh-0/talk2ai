package app.talk2ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.talk2ai.R
import app.talk2ai.settings.TalkSettings

/** What the assistant should always know about the user: their places, languages and tastes. */
@Composable
fun AboutCard(profile: String, onSave: (String) -> Unit, facts: Map<String, String>, forget: (String) -> Unit) {
    SectionCard(title = "About you", icon = R.drawable.ic_person) {
        Caption(
            "The assistant reads this before every conversation. Write it like a note to a friend, in any " +
                "language: home, work and school addresses, places you often go, the languages you speak, music " +
                "you like. Then \"take me home\" or \"play something I like\" just work. It goes to the assistant " +
                "you picked with each question, and stays on this phone otherwise.",
        )
        Text("Saved by voice", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
        Caption("Say “Remember my work address is…” or “Forget my work address”. Saved facts go to your selected AI with your profile, except Dot.")
        facts.forEach { (key, value) ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("$key · $value", modifier = Modifier.weight(1f))
                TextButton(onClick = { forget(key) }) { Text("Forget") }
            }
        }
        var draft by rememberSaveable(profile) { mutableStateOf(profile) }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(TalkSettings.PROFILE_MAX_CHARS) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(EXAMPLE) },
            minLines = MIN_LINES,
            maxLines = MAX_LINES,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(draft) }, enabled = draft.trim() != profile) { Text("Save") }
            if (draft != profile) TextButton(onClick = { draft = profile }) { Text("Undo") }
        }
    }
}

private const val MIN_LINES = 4
private const val MAX_LINES = 12
private const val EXAMPLE = "Home: Rua …, Cascais. Work: … Kids' school: … I speak Russian and English, " +
    "some Portuguese. I like Kino, Queen and Portuguese fado."
