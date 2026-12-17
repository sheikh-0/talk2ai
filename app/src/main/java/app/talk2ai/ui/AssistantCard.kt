package app.talk2ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.talk2ai.R
import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.ApiUsage
import app.talk2ai.assistant.Provider
import app.talk2ai.settings.TalkSettings
import app.talk2ai.settings.GeminiVoice
import java.util.Locale

/** Who answers (provider, key, model), web search, the monthly limit and what it has cost. */
@Composable
fun AssistantCard(ui: PhoneUi, actions: PhoneActions) {
    SectionCard(title = "Assistant", icon = R.drawable.ic_key) {
        Choice(Provider.entries, ui.provider, { it.label }, actions.onSelectProvider)
        Caption(providerCaption(ui.provider))
        key(ui.provider) { ApiKeyField(ui.provider, ui.keyHint, actions.onSaveApiKey) }
        if (ui.provider == Provider.DOT) {
            HorizontalDivider()
            SlackReplies(ui.slackRepliesAllowed, actions.onAllowSlackReplies)
        }
        // Dot has no models, no search switch and nothing billed per answer.
        if (ui.provider.metered) {
            if (ui.provider == Provider.CHATGPT) {
                HorizontalDivider()
                LiveVoice(ui.liveVoice, ui.liveModel, actions)
            }
            val nativeGemini = ui.provider == Provider.GEMINI && ui.geminiLive
            if (ui.provider == Provider.GEMINI) {
                HorizontalDivider()
                SwitchRow(
                    title = "Gemini 4 Live",
                    caption = "Send speech directly to Gemini and hear its voice. Works on eligible free projects without Search or Maps grounding. Turn off to use text models.",
                    checked = ui.geminiLive,
                    onChange = actions.onGeminiLive,
                )
                if (nativeGemini) {
                    Text("Voice", style = MaterialTheme.typography.titleSmall)
                    Choice(GeminiVoice.entries, ui.geminiVoice, { it.name }, actions.onGeminiVoice)
                    SwitchRow(
                        title = "Interrupt by voice",
                        caption = "Off by default to prevent speaker echo. Turn on to talk over replies, preferably with headphones.",
                        checked = ui.geminiInterrupt,
                        onChange = actions.onGeminiInterrupt,
                    )
                    Caption("Estimates use paid rates even on the free tier. Google determines actual charges and quotas.")
                    if (ui.keyHint != null) key(ui.keyHint, ui.geminiVoice, ui.geminiInterrupt) {
                        val scope = rememberCoroutineScope()
                        var checking by remember { mutableStateOf(false) }
                        var result by remember { mutableStateOf<String?>(null) }
                        OutlinedButton(enabled = !checking && !ui.talk.active, onClick = {
                            checking = true
                            result = null
                            scope.launch {
                                try { result = actions.onCheckGemini() } finally { checking = false }
                            }
                        }) { Text(if (checking) "Checking…" else "Test Gemini Live") }
                        Caption(result ?: "Checks for audio with one test request. No microphone, profile or location.")
                    }
                }
            }
            if (!nativeGemini && ui.keyHint != null) {
                HorizontalDivider()
                ModelPicker(ui.model, actions.onSelectModel)
                if (ui.provider == Provider.CHATGPT && ui.liveVoice) {
                    Caption("In voice mode this model only looks things up on the web for the voice model.")
                }
            }
            if (!nativeGemini) {
                HorizontalDivider()
                SwitchRow(
                    title = "Search the web",
                    caption = "For weather, traffic, news and other live questions. The assistant searches only when it " +
                        "needs to. A searching answer takes longer (often 10 to 20 seconds) and costs about " +
                        "${formatCents(ui.model.searchExchangeUsd)} with ${ui.model.shortLabel}, mostly for reading the results.",
                    checked = ui.webSearch,
                    onChange = actions.onWebSearch,
                )
            }
            HorizontalDivider()
            LimitPicker(ui.monthlyLimitUsd, actions.onSelectLimit)
            HorizontalDivider()
            Spending(ui.usage, ui.month, ui.monthlyLimitUsd, actions.onResetUsage)
        }
    }
}

@Composable
private fun LiveVoice(enabled: Boolean, model: AiModel, actions: PhoneActions) {
    SwitchRow(
        title = "Voice mode",
        caption = "ChatGPT hears you directly and answers in its own voice (OpenAI Realtime), like a phone call: " +
            "quicker, more natural, and better with place names in other languages. It costs more: roughly " +
            "5 to 10 cents a minute of talking, about a third of that with mini. Off: your words are recognized " +
            "on the phone and the answer is read aloud.",
        checked = enabled,
        onChange = actions.onLiveVoice,
    )
    if (enabled) Choice(AiModel.LIVE, model, AiModel::shortLabel, actions.onSelectLiveModel)
}

@Composable
private fun SlackReplies(allowed: Boolean, onAllow: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (allowed) "Replies through Slack notifications allowed" else "Allow replies through Slack notifications",
            style = MaterialTheme.typography.titleSmall,
        )
        Caption(
            "Dot answers only messages you send yourself, so your question goes out as a reply to the latest Slack " +
                "notification from your dot. Talk2AI keeps only that notification's reply button and ignores " +
                "Slack message text. Dot's notifications reach the phone only while Slack on the computer is idle.",
        )
        if (!allowed) OutlinedButton(onClick = onAllow) { Text("Allow notification access") }
    }
}

private fun providerCaption(provider: Provider): String = when (provider) {
    Provider.CHATGPT -> "Use your OpenAI API key. Voice mode sends speech directly to OpenAI."
    Provider.GEMINI -> "Use a Gemini API key from Google AI Studio. Live mode streams audio to Google and supports mixed-language requests."
    Provider.DOT ->
        "Experimental: works only while a Slack notification from your dot is on the phone, and Slack often " +
            "doesn't send one. Talks to your ChatGPT dot in its Slack direct messages, and reads its messages out " +
            "as they arrive. Needs " +
            "the Slack app on this phone, signed in to the dot's workspace, and a Slack user token from your own " +
            "app at ${provider.keySite} with the scopes im:history, im:read and users:read, to read Dot's answers."
    else ->
        "Answers come from ${provider.label}, with your ${provider.company} ${provider.keyName} (${provider.keySite}). " +
            "Speech recognition and the reading voice run on the phone at no cost."
}

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                label = { Text(label(option), maxLines = 1) },
            )
        }
    }
}

@Composable
private fun ApiKeyField(provider: Provider, hint: String?, onSave: (Provider, String?) -> Unit) {
    if (hint != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${provider.company} ${provider.keyName} saved", style = MaterialTheme.typography.titleSmall)
                Caption("Ends in $hint")
            }
            TextButton(onClick = { onSave(provider, null) }) { Text("Remove") }
        }
        return
    }
    var draft by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("${provider.company} ${provider.keyName}") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
    Button(
        onClick = {
            onSave(provider, draft)
            draft = ""
        },
        enabled = draft.isNotBlank(),
    ) { Text(if (provider.keyName == "API key") "Save key" else "Save token") }
}

@Composable
private fun ModelPicker(selected: AiModel, onSelect: (AiModel) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Model", style = MaterialTheme.typography.titleSmall)
        Choice(AiModel.of(selected.provider), selected, AiModel::shortLabel, onSelect)
        Caption("${selected.label}: ${TIER_NOTES.getValue(selected.tier)} About ${formatCents(selected.typicalExchangeUsd)} per answer.")
    }
}

private val TIER_NOTES = mapOf(
    AiModel.Tier.BEST to "the strongest model.",
    AiModel.Tier.BALANCED to "fast and good for everyday questions.",
    AiModel.Tier.CHEAPEST to "the fastest and cheapest.",
)

@Composable
private fun LimitPicker(limitUsd: Int?, onSelect: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Monthly limit", style = MaterialTheme.typography.titleSmall)
            Caption("For all assistants together. Once reached, none is asked again until the month ends.")
        }
        Box {
            OutlinedButton(onClick = { open = true }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Text(limitLabel(limitUsd))
                Spacer(Modifier.width(4.dp))
                Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                TalkSettings.LIMIT_CHOICES_USD.forEach { choice ->
                    DropdownMenuItem(
                        text = { Text(limitLabel(choice)) },
                        onClick = {
                            open = false
                            onSelect(choice)
                        },
                        trailingIcon = if (choice == limitUsd) {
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

@Composable
private fun Spending(usage: ApiUsage, month: String, limitUsd: Int?, onReset: () -> Unit) {
    val spent = usage.spentUsdIn(month)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("This month", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                ApiUsage.formatUsd(spent) + (limitUsd?.let { " of $$it" } ?: ""),
                style = MaterialTheme.typography.titleSmall,
                color = if (usage.limitMessage(limitUsd, month) != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
        if (limitUsd != null) {
            LinearProgressIndicator(
                progress = { (spent / limitUsd).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                // The default track is pale enough to read as a full bar at $0.
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption(
                "Since reset: ${count(usage.answers, "answer")} · ${count(usage.searches, "search", "searches")} · " +
                    "${formatTokens(usage.inputTokens)} in / ${formatTokens(usage.outputTokens)} out tokens · " +
                    "≈ ${ApiUsage.formatUsd(usage.costUsd)}",
                modifier = Modifier.weight(1f),
            )
            if (usage.answers > 0) TextButton(onClick = onReset) { Text("Reset") }
        }
        Caption("Estimated from list prices.")
    }
}

private fun count(n: Long, one: String, many: String = one + "s") = "$n ${if (n == 1L) one else many}"

private fun limitLabel(usd: Int?): String = usd?.let { "$$it" } ?: "No limit"

private fun formatTokens(tokens: Long): String = String.format(Locale.US, "%,d", tokens)

/** "1.4¢" for a cent or more, "0.02¢" below one. */
private fun formatCents(usd: Double): String {
    val cents = usd * CENTS_PER_USD
    return String.format(Locale.US, if (cents >= 1) "%.1f¢" else "%.2f¢", cents)
}

private const val CENTS_PER_USD = 100
