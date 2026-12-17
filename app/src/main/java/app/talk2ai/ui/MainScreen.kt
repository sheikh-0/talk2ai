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
import androidx.compose.material3.LinearProgressIndicator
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
import app.talk2ai.BuildConfig
import app.talk2ai.R
import app.talk2ai.assistant.Turn
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.talk.TalkState
import app.talk2ai.voice.SpeechPack
import app.talk2ai.voice.SpeechListener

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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Talk2AI", style = MaterialTheme.typography.headlineMedium)
                Text("v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            TalkCard(ui, actions)
            AssistantCard(ui, actions)
            AboutCard(ui.profile, actions.onSaveProfile, ui.facts, actions.onForget)
            ActionsCard(ui, actions)
            VoiceCard(ui, actions)
            DiagnosticsCard()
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
        talk.confirmationId?.let { id ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { actions.onConfirm(id, false) }) { Text("No") }
                Button(onClick = { actions.onConfirm(id, true) }) { Text("Yes") }
            }
        }
        (talk.local ?: ui.incoming?.takeIf { talk.confirmationId == null })?.let { text ->
            Text(text, style = MaterialTheme.typography.bodyLarge)
            if (ui.incoming == text) TextButton(onClick = actions.onDismissMessage) { Text("Dismiss message") }
            HorizontalDivider()
        }
        if (!ui.micAllowed) {
            Caption("Talk2AI needs the microphone, in the car and on the phone.")
            Button(onClick = actions.onAllowMic) { Text("Allow microphone") }
            return@SectionCard
        }
        SwitchRow(
            title = if (ui.drive) "Listening for “Hey Jarvis”" else "Drive mode",
            caption = if (ui.drive) "Wait for the tone, then speak. Stop here or in the notification."
                else "Say “Hey Jarvis” with the screen locked. Wake detection runs on the phone mic for up to 8 hours.",
            checked = ui.drive,
            onChange = actions.onDrive,
        )
        SwitchRow(
            title = "Start Drive mode above 10 km/h",
            caption = "Check GPS speed only while this phone screen is open. After 6 seconds above 10 km/h, start listening for wake phrases. This can also trigger as a passenger. Stop pauses auto-start for 15 minutes.",
            checked = ui.autoDrive,
            onChange = actions.onAutoDrive,
        )
        ui.autoDriveStatus?.let { Caption(it) }
        SwitchRow(
            title = "Choose assistant by voice",
            caption = "In drive mode, say “Yo Claude”, “Yo Dot”, “Yo Gemini” or “Yo ChatGPT”. “Hey Jarvis” uses your default. Each needs its own setup.",
            checked = ui.namedWake,
            onChange = actions.onNamedWake,
        )
        ui.driveError?.let { Caption(it, color = MaterialTheme.colorScheme.error) }
        HorizontalDivider()
        talk.transcript.takeLast(VISIBLE_TURNS).forEach { Bubble(it) }
        talk.partial?.takeIf { talk.phase == TalkState.Phase.LISTENING }?.let { Bubble(Turn.user(it), pending = true) }
        if (talk.message != SpeechListener.LANGUAGE_MISSING.message || ui.packs.none { it.language == ui.language }) {
            talk.message?.takeUnless { it == talk.local }?.let { Caption(it, color = MaterialTheme.colorScheme.error) }
        }
        ui.packs.forEach { pack ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Caption(pack.label) }
                if (pack.retryable) TextButton(onClick = { actions.onPrepareSpeech(pack.language) }) {
                    Text(if (pack.stage == SpeechPack.Stage.FAILED) "Retry" else "Check")
                }
            }
            if (pack.percent != null) {
                LinearProgressIndicator(progress = { pack.percent / 100f }, modifier = Modifier.fillMaxWidth())
            } else if (pack.stage == SpeechPack.Stage.REQUESTING) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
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
            Text(if (ui.drive && !talk.active) "Ready · Hey Jarvis" else if (talk.active) "${ui.conversationProvider.label} · ${statusText(talk)}" else statusText(talk), style = MaterialTheme.typography.bodyLarge)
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
    TalkState.Phase.CONNECTING -> "Connecting…"
    TalkState.Phase.THINKING -> "Thinking…"
    TalkState.Phase.SPEAKING -> "Speaking…"
}

@Composable
private fun VoiceCard(ui: PhoneUi, actions: PhoneActions) {
    SectionCard(title = "Voice", icon = R.drawable.ic_voice) {
        LanguagePicker(
            title = "I speak",
            caption = "The language speech recognition listens for.",
            options = SpeechLanguage.entries,
            selected = ui.language,
            label = { it.label },
            onSelect = actions.onSelectLanguage,
        )
        HorizontalDivider()
        LanguagePicker(
            title = "Second language",
            caption = "For mixed addresses. Download both speech packs. Android 14+ recognizers may support switching. Gemini Live and ChatGPT voice hear both directly.",
            options = listOf(null) + SpeechLanguage.entries.filter { it != ui.language },
            selected = ui.secondLanguage?.takeIf { it != ui.language },
            label = { it?.label ?: "Off" },
            onSelect = actions.onSecondLanguage,
        )
        listOfNotNull(ui.language, ui.secondLanguage).distinct().forEach { language ->
            val pack = ui.packs.find { it.language == language }
            if (pack == null || pack.retryable) {
                TextButton(onClick = { actions.onPrepareSpeech(language) }) {
                    Text("Prepare ${language.label} speech")
                }
            } else {
                Caption(pack.label)
            }
        }
        HorizontalDivider()
        LanguagePicker(
            title = "Answers in",
            caption = "The language the assistant answers and reads in. You can also say \"answer in English\".",
            options = listOf(null) + SpeechLanguage.entries,
            selected = ui.answerLanguage,
            label = { it?.label ?: "Same as I speak" },
            onSelect = actions.onSelectAnswerLanguage,
        )
        HorizontalDivider()
        SwitchRow(
            title = "Say \"over\" to finish (text mode)",
            caption = "End what you say with \"over\" (or \"приём\", \"câmbio\") and the assistant answers at once, " +
                "without waiting for a pause.",
            checked = ui.endWord,
            onChange = actions.onEndWord,
        )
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
                Caption("Used for text replies and destination checks. Pick the voice and speed in Android's settings.")
            }
            TextButton(onClick = actions.onVoiceSettings) { Text("Open") }
        }
    }
}

@Composable
private fun <T> LanguagePicker(
    title: String,
    caption: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Caption(caption)
        }
        Box {
            OutlinedButton(onClick = { open = true }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Text(label(selected))
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { language ->
                    DropdownMenuItem(
                        text = { Text(label(language)) },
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
