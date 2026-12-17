package app.talk2ai.ui

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.ApiUsage
import app.talk2ai.assistant.Provider
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.settings.GeminiVoice
import app.talk2ai.talk.TalkState
import app.talk2ai.voice.SpeechPack

/** Everything the phone screen shows. */
data class PhoneUi(
    val talk: TalkState,
    val micAllowed: Boolean,
    val provider: Provider,
    val keyHints: Map<Provider, String?>,
    val models: Map<Provider, AiModel>,
    val webSearch: Boolean,
    val monthlyLimitUsd: Int?,
    val usage: ApiUsage,
    val month: String,
    val language: SpeechLanguage,
    val followUp: Boolean,
    /** Whether Talk2AI has notification access: to control YouTube Music, and to reply to Dot. */
    val slackRepliesAllowed: Boolean = false,
    val shareLocation: Boolean = true,
    val locationAllowed: Boolean = false,
    /** null: answers come in the language the user speaks. */
    val answerLanguage: SpeechLanguage? = null,
    val endWord: Boolean = true,
    val geminiLive: Boolean = true,
    val geminiVoice: GeminiVoice = GeminiVoice.Zephyr,
    val geminiInterrupt: Boolean = false,
    val liveVoice: Boolean = false,
    val liveModel: AiModel = AiModel.GPT_REALTIME,
    val profile: String = "",
    val facts: Map<String, String> = emptyMap(),
    val autoDrive: Boolean = false,
    val autoDriveStatus: String? = null,
    val drive: Boolean = false,
    val namedWake: Boolean = false,
    val conversationProvider: Provider = provider,
    val driveError: String? = null,
    val secondLanguage: SpeechLanguage? = null,
    val packs: List<SpeechPack> = emptyList(),
    val contactsAllowed: Boolean = false,
    val callsAllowed: Boolean = false,
    val messages: Boolean = false,
    val announce: Boolean = false,
    val incoming: String? = null,
) {
    val model: AiModel get() = models.getValue(provider)
    val keyHint: String? get() = keyHints[provider]
}

class PhoneActions(
    val onTalk: () -> Unit,
    val onStop: () -> Unit,
    val onNewConversation: () -> Unit,
    val onAllowMic: () -> Unit,
    val onSelectProvider: (Provider) -> Unit,
    val onSaveApiKey: (Provider, String?) -> Unit,
    val onSelectModel: (AiModel) -> Unit,
    val onWebSearch: (Boolean) -> Unit,
    val onSelectLimit: (Int?) -> Unit,
    val onResetUsage: () -> Unit,
    val onSelectLanguage: (SpeechLanguage) -> Unit,
    val onFollowUp: (Boolean) -> Unit,
    val onVoiceSettings: () -> Unit,
    val onAllowSlackReplies: () -> Unit = {},
    val onShareLocation: (Boolean) -> Unit = {},
    val onAllowLocation: () -> Unit = {},
    val onSelectAnswerLanguage: (SpeechLanguage?) -> Unit = {},
    val onEndWord: (Boolean) -> Unit = {},
    val onCheckGemini: suspend () -> String = { "" },
    val onGeminiLive: (Boolean) -> Unit = {},
    val onGeminiVoice: (GeminiVoice) -> Unit = {},
    val onGeminiInterrupt: (Boolean) -> Unit = {},
    val onLiveVoice: (Boolean) -> Unit = {},
    val onSelectLiveModel: (AiModel) -> Unit = {},
    val onNamedWake: (Boolean) -> Unit = {},
    val onAutoDrive: (Boolean) -> Unit = {},
    val onDrive: (Boolean) -> Unit = {},
    val onPrepareSpeech: (SpeechLanguage) -> Unit = {},
    val onSecondLanguage: (SpeechLanguage?) -> Unit = {},
    val onForget: (String) -> Unit = {},
    val onConfirm: (Long, Boolean) -> Unit = { _, _ -> },
    val onAllowContacts: () -> Unit = {},
    val onAllowCalls: () -> Unit = {},
    val onMessages: (Boolean) -> Unit = {},
    val onAnnounce: (Boolean) -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onSaveProfile: (String) -> Unit = {},
)
