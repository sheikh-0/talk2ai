package app.talk2ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.talk2ai.R
import app.talk2ai.assistant.Turn
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.talk.TalkState

@Composable
fun MainScreen(ui: PhoneUi, actions: PhoneActions) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Talk2AI", style = MaterialTheme.typography.headlineMedium)
            Caption("In the car, open Talk2AI and tap the mic. You can also try it here on the phone.")
            TalkCard(ui, actions)
            AssistantCard(ui, actions)
            VoiceCard(ui, actions)
        }
    }
}

@Composable
private fun TalkCard(ui: PhoneUi, actions: PhoneActions) {
    val talk = ui.talk
    SectionCard(
        title = "Conversation",
        icon = R.drawable.ic_mic,
        trailing = {
            if (talk.transcript.isNotEmpty()) TextButton(onClick = actions.onNewConversation) { Text("New") }
        },
    ) {
        if (!ui.micAllowed) {
            Caption("Talk2AI needs the microphone, in the car and on the phone.")
            Button(onClick = actions.onAllowMic) { Text("Allow microphone") }
            return@SectionCard
        }
        talk.transcript.takeLast(VISIBLE_TURNS).forEach { Bubble(it) }
        talk.partial?.takeIf { talk.phase == TalkState.Phase.LISTENING }?.let { Bubble(Turn.user(it), pending = true) }
        talk.message?.let { Caption(it, color = MaterialTheme.colorScheme.error) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(
                onClick = if (talk.active) actions.onStop else actions.onTalk,
                modifier = Modifier.size(56.dp),
                colors = IconButtonDefaults.filledIconButtonColors(),
            ) {
                Icon(
                    painterResource(if (talk.active) R.drawable.ic_stop else R.drawable.ic_mic),
                    contentDescription = if (talk.active) "Stop" else "Talk",
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(statusText(talk), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Bubble(turn: Turn, pending: Boolean = false) {
    val mine = turn.role == Turn.Role.USER
    val colors = MaterialTheme.colorScheme
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (mine) colors.primaryContainer else colors.surfaceContainerHighest,
            contentColor = if (mine) colors.onPrimaryContainer else colors.onSurface,
            modifier = Modifier.fillMaxWidth(BUBBLE_WIDTH),
        ) {
            Text(
                turn.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (pending) colors.onSurfaceVariant else androidx.compose.ui.graphics.Color.Unspecified,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

private fun statusText(talk: TalkState): String = when (talk.phase) {
    TalkState.Phase.IDLE -> "Tap to talk"
    TalkState.Phase.LISTENING -> if (talk.followUp) "Anything else?" else "Listening…"
    TalkState.Phase.THINKING -> "Thinking…"
    TalkState.Phase.SPEAKING -> "Speaking…"
}

@Composable
private fun VoiceCard(ui: PhoneUi, actions: PhoneActions) {
    SectionCard(title = "Voice", icon = R.drawable.ic_voice) {
        LanguagePicker(ui.language, actions.onSelectLanguage)
        HorizontalDivider()
        SwitchRow(
            title = "Keep the conversation going",
            caption = "After answering, listen again for a few seconds so you can follow up without tapping.",
            checked = ui.followUp,
            onChange = actions.onFollowUp,
        )
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Reading voice", style = MaterialTheme.typography.titleSmall)
                Caption("Answers are read by the phone's text-to-speech. Pick its voice and speed in Android's settings.")
            }
            TextButton(onClick = actions.onVoiceSettings) { Text("Open") }
        }
    }
}

@Composable
private fun LanguagePicker(selected: SpeechLanguage, onSelect: (SpeechLanguage) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Language", style = MaterialTheme.typography.titleSmall)
            Caption("What you speak; answers come back in the same language.")
        }
        Box {
            OutlinedButton(onClick = { open = true }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Text(selected.label)
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                SpeechLanguage.entries.forEach { language ->
                    DropdownMenuItem(
                        text = { Text(language.label) },
                        onClick = {
                            open = false
                            onSelect(language)
                        },
                        trailingIcon = if (language == selected) {
                            { Icon(painterResource(R.drawable.ic_check), contentDescription = "Selected") }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

private const val VISIBLE_TURNS = 6
private const val BUBBLE_WIDTH = 0.85f
