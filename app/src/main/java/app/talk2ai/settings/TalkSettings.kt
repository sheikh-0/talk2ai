package app.talk2ai.settings

import app.talk2ai.diagnostics.Event as Trace
import android.content.Context
import androidx.core.content.edit
import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.Provider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Everything chosen on the phone. API keys live in their own preferences file, excluded from
 * backup and device transfer (see res/xml); app-private storage keeps them from other apps.
 */
class TalkSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val secrets = context.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)

    private val _provider = MutableStateFlow(Provider.byName(prefs.getString(KEY_PROVIDER, null)) ?: Provider.DEFAULT)

    /** Who answers. */
    val provider: StateFlow<Provider> = _provider.asStateFlow()

    private val _models = MutableStateFlow(Provider.entries.associateWith(::loadModel))

    /** The model chosen for each provider. */
    val models: StateFlow<Map<Provider, AiModel>> = _models.asStateFlow()

    private val _keyHints = MutableStateFlow(Provider.entries.associateWith { hintFor(apiKey(it)) })

    /** Last characters of each saved key for display; providers without a key are absent. */
    val keyHints: StateFlow<Map<Provider, String?>> = _keyHints.asStateFlow()

    private val _webSearch = MutableStateFlow(prefs.getBoolean(KEY_WEB_SEARCH, true))

    /** Whether the assistant may search the web for live answers (weather, traffic, news). */
    val webSearch: StateFlow<Boolean> = _webSearch.asStateFlow()

    private val _monthlyLimitUsd = MutableStateFlow(prefs.getInt(KEY_LIMIT, NO_LIMIT).takeIf { it > 0 })

    /** Dollars per calendar month after which no assistant is asked any more; null = no limit. */
    val monthlyLimitUsd: StateFlow<Int?> = _monthlyLimitUsd.asStateFlow()

    private val _language = MutableStateFlow(
        SpeechLanguage.byTag(prefs.getString(KEY_LANGUAGE, null)) ?: SpeechLanguage.forLocale(Locale.getDefault()),
    )
    val language: StateFlow<SpeechLanguage> = _language.asStateFlow()

    private val _answerLanguage = MutableStateFlow(SpeechLanguage.byTag(prefs.getString(KEY_ANSWER_LANGUAGE, null)))

    /** The language answers are given and read in; null: the language the user speaks. */
    val answerLanguage: StateFlow<SpeechLanguage?> = _answerLanguage.asStateFlow()

    /** Per-utterance recognition hint only. Never persist an automatic detection. */
    internal var detectedLanguage: SpeechLanguage? = null
    val spokenLanguage: SpeechLanguage get() = detectedLanguage ?: _language.value
    val voiceLanguage: SpeechLanguage get() = _answerLanguage.value ?: spokenLanguage

    private val _shareLocation = MutableStateFlow(prefs.getBoolean(KEY_SHARE_LOCATION, true))

    /** Whether the car's location goes to the assistant with each question (needs the location permission). */
    val shareLocation: StateFlow<Boolean> = _shareLocation.asStateFlow()

    private val _followUp = MutableStateFlow(prefs.getBoolean(KEY_FOLLOW_UP, true))

    /** Whether the assistant listens again after answering, so the user can just keep talking. */
    val followUp: StateFlow<Boolean> = _followUp.asStateFlow()

    fun model(provider: Provider): AiModel = _models.value.getValue(provider)

    fun setProvider(provider: Provider) {
        Trace.SETTING("provider" to provider)
        _provider.value = provider
        prefs.edit { putString(KEY_PROVIDER, provider.name) }
    }

    /** Chooses [model] for its provider; doesn't switch provider. */
    fun setModel(model: AiModel) {
        if (model.live) return
        Trace.SETTING("model" to model)
        _models.update { it + (model.provider to model) }
        prefs.edit { putString(modelKey(model.provider), model.id) }
    }

    fun setWebSearch(enabled: Boolean) {
        Trace.SETTING("webSearch" to enabled)
        _webSearch.value = enabled
        prefs.edit { putBoolean(KEY_WEB_SEARCH, enabled) }
    }

    fun setMonthlyLimit(usd: Int?) {
        Trace.SETTING("monthlyLimit" to (usd != null), "cleared" to (usd == null))
        val value = usd?.takeIf { it > 0 }
        _monthlyLimitUsd.value = value
        prefs.edit { putInt(KEY_LIMIT, value ?: NO_LIMIT) }
    }

    fun setLanguage(language: SpeechLanguage) {
        Trace.SETTING("language" to language)
        detectedLanguage = null
        if (_secondLanguage.value == language && _language.value != language) setSecondLanguage(_language.value)
        _language.value = language
        prefs.edit { putString(KEY_LANGUAGE, language.tag) }
    }

    fun setAnswerLanguage(language: SpeechLanguage?) {
        Trace.SETTING("answerLanguage" to language, "cleared" to (language == null))
        _answerLanguage.value = language
        prefs.edit { if (language == null) remove(KEY_ANSWER_LANGUAGE) else putString(KEY_ANSWER_LANGUAGE, language.tag) }
    }

    private val _autoDrive = MutableStateFlow(prefs.getBoolean("auto_drive", false))
    val autoDrive = _autoDrive.asStateFlow()
    fun setAutoDrive(enabled: Boolean) {
        Trace.SETTING("autoDrive" to enabled)
        prefs.edit { putBoolean("auto_drive", enabled); remove("auto_drive_resume") }
        _autoDrive.value = enabled
    }

    /** Respect Stop across app and activity restarts. A manual start always remains available. */
    fun pauseAutoDrive() {
        if (_autoDrive.value) prefs.edit { putLong("auto_drive_resume", System.currentTimeMillis() + PAUSE_MS) }
    }

    fun autoDriveDelay() = (prefs.getLong("auto_drive_resume", 0L) - System.currentTimeMillis()).coerceIn(0L, PAUSE_MS)

    private val _geminiLive = MutableStateFlow(prefs.getBoolean("gemini_live", true))
    val geminiLive = _geminiLive.asStateFlow()
    fun setGeminiLive(enabled: Boolean) {
        Trace.SETTING("geminiLive" to enabled)
        _geminiLive.value = enabled
        prefs.edit { putBoolean("gemini_live", enabled) }
    }

    private val _geminiVoice = MutableStateFlow(
        GeminiVoice.entries.firstOrNull { it.name == prefs.getString("gemini_voice", null) } ?: GeminiVoice.Zephyr
    )
    val geminiVoice = _geminiVoice.asStateFlow()
    fun setGeminiVoice(voice: GeminiVoice) {
        Trace.SETTING("geminiVoice" to voice)
        _geminiVoice.value = voice
        prefs.edit { putString("gemini_voice", voice.name) }
    }

    private val _geminiInterrupt = MutableStateFlow(prefs.getBoolean("gemini_interrupt", false))
    val geminiInterrupt = _geminiInterrupt.asStateFlow()
    fun setGeminiInterrupt(enabled: Boolean) {
        Trace.SETTING("geminiInterrupt" to enabled)
        _geminiInterrupt.value = enabled
        prefs.edit { putBoolean("gemini_interrupt", enabled) }
    }

    fun usesLive(provider: Provider) = when (provider) {
        Provider.GEMINI -> geminiLive.value
        Provider.CHATGPT -> liveVoice.value
        else -> false
    }

    private val _liveVoice = MutableStateFlow(prefs.getBoolean(KEY_LIVE_VOICE, true))

    /** ChatGPT answers speech to speech (its own voice, OpenAI Realtime) instead of read-aloud text. */
    val liveVoice: StateFlow<Boolean> = _liveVoice.asStateFlow()

    fun setLiveVoice(enabled: Boolean) {
        Trace.SETTING("liveVoice" to enabled)
        _liveVoice.value = enabled
        prefs.edit { putBoolean(KEY_LIVE_VOICE, enabled) }
    }

    private val _liveModel = MutableStateFlow(
        AiModel.byId(prefs.getString(KEY_LIVE_MODEL, null))?.takeIf { it in AiModel.LIVE } ?: AiModel.GPT_REALTIME,
    )

    /** The speech-to-speech model for ChatGPT's voice mode. */
    val liveModel: StateFlow<AiModel> = _liveModel.asStateFlow()

    fun setLiveModel(model: AiModel) {
        if (model !in AiModel.LIVE) return
        Trace.SETTING("liveModel" to model)
        _liveModel.value = model
        prefs.edit { putString(KEY_LIVE_MODEL, model.id) }
    }

    private val _endWord = MutableStateFlow(prefs.getBoolean(KEY_END_WORD, true))

    /** Saying "over" ends the turn at once instead of after a pause. */
    val endWord: StateFlow<Boolean> = _endWord.asStateFlow()

    fun setEndWord(enabled: Boolean) {
        Trace.SETTING("endWord" to enabled)
        _endWord.value = enabled
        prefs.edit { putBoolean(KEY_END_WORD, enabled) }
    }

    // Personal (addresses), so it's kept with the keys, out of backups.
    private val _profile = MutableStateFlow(secrets.getString(KEY_PROFILE, null).orEmpty())

    /** What the user wants the assistant to know about them: places, languages, tastes. */
    val profile: StateFlow<String> = _profile.asStateFlow()

    fun setProfile(text: String) {
        val clean = text.trim().take(PROFILE_MAX_CHARS)
        _profile.value = clean
        secrets.edit { if (clean.isEmpty()) remove(KEY_PROFILE) else putString(KEY_PROFILE, clean) }
    }

    private val _facts = MutableStateFlow(Memory.decode(secrets.getString("facts", null) ?: "{}"))
    val facts = _facts.asStateFlow()
    fun about() = Memory.describe(profile.value, facts.value)

    /** Main thread. null removes one entry. No silent eviction. */
    fun saveFact(raw: String, value: String?): String? {
        val key = Memory.key(raw)
        val current = _facts.value
        if (!Memory.validKey(key) || (value != null && !Memory.validValue(value))) return "Use a shorter name or value"
        if (value == null && key !in current) return "I couldn't find that saved fact. Check About you."
        if (value != null && key !in current && current.size >= Memory.MAX_FACTS) return "Memory is full. Forget a fact first."
        val next = if (value == null) current - key else current + (key to value)
        secrets.edit { putString("facts", Memory.encode(next)) }
        _facts.value = next
        Trace.SETTING("facts" to next.size, "removed" to (value == null))
        return null
    }

    private val _messages = MutableStateFlow(prefs.getBoolean("messages", false))
    val messages = _messages.asStateFlow()
    fun setMessages(enabled: Boolean) {
        _messages.value = enabled
        prefs.edit { putBoolean("messages", enabled) }
    }
    private val _announce = MutableStateFlow(prefs.getBoolean("announce", false))
    val announce = _announce.asStateFlow()
    fun setAnnounce(enabled: Boolean) {
        _announce.value = enabled
        prefs.edit { putBoolean("announce", enabled) }
    }

    private val _namedWake = MutableStateFlow(prefs.getBoolean("named_wake", false))
    val namedWake = _namedWake.asStateFlow()
    fun setNamedWake(enabled: Boolean) {
        Trace.SETTING("namedWake" to enabled)
        _namedWake.value = enabled
        prefs.edit { putBoolean("named_wake", enabled) }
    }

    private val _secondLanguage = MutableStateFlow(SpeechLanguage.byTag(prefs.getString("second_language", null)))
    val secondLanguage = _secondLanguage.asStateFlow()
    fun setSecondLanguage(language: SpeechLanguage?) {
        Trace.SETTING("secondLanguage" to language, "cleared" to (language == null))
        detectedLanguage = null
        _secondLanguage.value = language
        prefs.edit { putString("second_language", language?.tag) }
    }

    fun setShareLocation(enabled: Boolean) {
        Trace.SETTING("shareLocation" to enabled)
        _shareLocation.value = enabled
        prefs.edit { putBoolean(KEY_SHARE_LOCATION, enabled) }
    }

    fun setFollowUp(enabled: Boolean) {
        Trace.SETTING("followUp" to enabled)
        _followUp.value = enabled
        prefs.edit { putBoolean(KEY_FOLLOW_UP, enabled) }
    }

    fun apiKey(provider: Provider): String? = secrets.getString(secretKey(provider), null)

    /** Saves [key] (trimmed) for [provider]; blank removes it. */
    fun setApiKey(provider: Provider, key: String?) {
        val value = key?.trim()?.takeIf(String::isNotEmpty)
        secrets.edit { if (value == null) remove(secretKey(provider)) else putString(secretKey(provider), value) }
        _keyHints.update { it + (provider to hintFor(value)) }
    }

    private fun loadModel(provider: Provider): AiModel =
        AiModel.byId(prefs.getString(modelKey(provider), null))?.takeIf { it.provider == provider && !it.live }
            ?: AiModel.defaultFor(provider)

    private fun hintFor(key: String?): String? = key?.let { "…" + it.takeLast(HINT_CHARS) }

    companion object {
        private const val PAUSE_MS = 15 * 60 * 1000L
        /** The choices offered on the phone, in dollars; null = no limit. */
        val LIMIT_CHOICES_USD: List<Int?> = listOf(null, 1, 2, 5, 10, 20)

        private const val PREFS = "settings"
        private const val SECRETS = "secrets"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_WEB_SEARCH = "web_search"
        private const val KEY_LIMIT = "monthly_limit_usd"
        private const val KEY_LANGUAGE = "speech_language"
        private const val KEY_FOLLOW_UP = "follow_up"
        private const val KEY_SHARE_LOCATION = "share_location"
        private const val KEY_ANSWER_LANGUAGE = "answer_language"
        private const val KEY_END_WORD = "end_word"
        private const val KEY_LIVE_VOICE = "live_voice"
        private const val KEY_LIVE_MODEL = "live_model"
        private const val KEY_PROFILE = "profile"
        const val PROFILE_MAX_CHARS = 4_000
        private const val HINT_CHARS = 4
        private const val NO_LIMIT = 0

        private fun modelKey(provider: Provider) = "model_" + provider.name.lowercase(Locale.ROOT)

        private fun secretKey(provider: Provider) = when (provider) {
            Provider.CLAUDE -> "anthropic_api_key"
            Provider.CHATGPT -> "openai_api_key"
            Provider.GEMINI -> "gemini_api_key"
            Provider.DOT -> "slack_user_token"
        }
    }
}
