package app.talk2ai

import android.content.ComponentName
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import app.talk2ai.live.RealtimeConversation
import app.talk2ai.live.GeminiLiveConversation
import app.talk2ai.live.GeminiSocket
import app.talk2ai.live.checkGeminiLive
import app.talk2ai.talk.LiveConversation
import okhttp3.OkHttpClient
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import android.content.Context
import androidx.car.app.CarContext
import app.talk2ai.actions.MusicPlayer
import app.talk2ai.assistant.AssistantPrompt
import app.talk2ai.actions.Navigator
import app.talk2ai.actions.PhoneActionRunner
import app.talk2ai.actions.YouTubeMusicSearch
import app.talk2ai.place.PhoneLocation
import app.talk2ai.assistant.ClaudeAssistant
import app.talk2ai.assistant.ApiUsageStore
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.RoutingAssistant
import app.talk2ai.assistant.http.GeminiProtocol
import app.talk2ai.assistant.http.HttpAssistant
import app.talk2ai.assistant.http.JsonApi
import app.talk2ai.assistant.http.OpenAiProtocol
import app.talk2ai.assistant.http.Protocol
import app.talk2ai.assistant.LimitedAssistant
import app.talk2ai.assistant.UsageRecordingAssistant
import app.talk2ai.assistant.slack.SlackDotAssistant
import app.talk2ai.assistant.slack.SlackReplyListener
import app.talk2ai.settings.TalkSettings
import app.talk2ai.talk.TalkEngine
import app.talk2ai.voice.AudioFocus
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.Speaker
import app.talk2ai.voice.SpeechListener
import app.talk2ai.voice.SpeechPacks
import android.util.Log
import app.talk2ai.wake.DriveService
import app.talk2ai.voice.CarMicInput
import app.talk2ai.voice.CuedInput
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Manual singletons, shared by the car and the phone so both show the same conversation.
 * Initialised in [Talk2AiApp.onCreate].
 */
object AppGraph {
    private lateinit var app: Context
    private val selected = MutableStateFlow(Provider.DEFAULT)
    val conversationProvider = selected.asStateFlow()
    fun resetProvider() { selected.value = settings.provider.value }
    val speechPacks by lazy { SpeechPacks(app) }
    lateinit var settings: TalkSettings
        private set
    lateinit var usage: ApiUsageStore
        private set
    lateinit var engine: TalkEngine
        private set
    lateinit var location: PhoneLocation
        private set

    /** Capture the chosen provider for this session, including named wake overrides. */
    private lateinit var liveConversation: (Provider, AudioInput) -> LiveConversation?

    private val liveClient by lazy { OkHttpClient.Builder().pingInterval(LIVE_PING_S, TimeUnit.SECONDS).build() }

    suspend fun testGemini(): String {
        if (engine.state.value.active) return "End the conversation before testing."
        limitMessage()?.let { return it }
        val key = settings.apiKey(Provider.GEMINI)?.takeIf(String::isNotBlank) ?: return Provider.GEMINI.noKeyMessage
        return checkGeminiLive(
            { GeminiSocket(liveClient, key, it) }, settings.geminiVoice.value, settings.geminiInterrupt.value, usage::add,
        )
    }

    /** The car session's context while the app is open on the car screen; set by the car session. */
    @Volatile
    var car: CarContext? = null

    fun init(context: Context) {
        app = context.applicationContext
        settings = TalkSettings(app)
        resetProvider()
        usage = ApiUsageStore(app)
        val language = { settings.language.value.label }
        val answerLanguage = { settings.answerLanguage.value?.label }
        val about = AssistantPrompt.About(profile = { settings.about() }, endWord = { settings.endWord.value })
        location = PhoneLocation(app)
        val place: suspend () -> String? = { if (settings.shareLocation.value) location.describe() else null }
        val claude = ClaudeAssistant(
            apiKey = { settings.apiKey(Provider.CLAUDE) },
            model = { settings.model(Provider.CLAUDE) },
            languageName = language,
            webSearch = settings.webSearch::value,
            answerLanguageName = answerLanguage,
            about = about,
            place = place,
            onError = { e -> Log.w(TAG, "Claude call failed: ${causes(e)}") },
        )
        val api = JsonApi()
        fun http(protocol: Protocol, search: () -> Boolean = settings.webSearch::value) = HttpAssistant(
            protocol = protocol,
            apiKey = { settings.apiKey(protocol.provider) },
            model = { settings.model(protocol.provider) },
            languageName = language,
            webSearch = search,
            answerLanguageName = answerLanguage,
            about = about,
            place = place,
            api = api,
            onError = { Log.w(TAG, "Call failed: $it") },
        )
        val voice = Speaker(app) { settings.voiceLanguage.locale }
        val dot = SlackDotAssistant(
            token = { settings.apiKey(Provider.DOT) },
            api = api,
            sendAsUser = { names, text -> SlackReplyListener.send(app, names, text) },
            announce = voice::say,
            onError = { Log.w(TAG, "Dot: $it") },
        )
        val routed = RoutingAssistant(
            provider = selected::value,
            assistants = mapOf(
                Provider.CLAUDE to claude,
                Provider.CHATGPT to http(OpenAiProtocol),
                Provider.GEMINI to http(GeminiProtocol),
                Provider.DOT to dot,
            ),
        )
        // The monthly limit covers the metered providers; Dot runs on the user's ChatGPT plan.
        val blocked = { if (selected.value.metered) limitMessage() else null }
        val assistant = LimitedAssistant(UsageRecordingAssistant(TracingAssistant(routed), usage::add), blocked)
        val scope = MainScope()
        engine = TalkEngine(
            scope = scope,
            assistant = assistant,
            voice = voice,
            focus = AudioFocus(app),
            followUp = settings.followUp::value,
            actions = PhoneActionRunner(
                settings = settings,
                prepareSpeech = speechPacks::request,
                navigator = Navigator(app) { car },
                music = MusicPlayer(app, ComponentName(app, SlackReplyListener::class.java)),
                search = YouTubeMusicSearch(api),
            ),
        )
        // ChatGPT's voice mode looks things up through the text model, which can search the web.
        val lookUp = UsageRecordingAssistant(TracingAssistant(http(OpenAiProtocol)), usage::add)
        liveConversation = { provider, input ->
            settings.apiKey(provider)?.takeIf(String::isNotBlank)?.let { key ->
                val prompt: suspend (List<Turn>) -> String = { history ->
                    AssistantPrompt.system(
                        today = LocalDate.now(),
                        languageName = language(),
                        webSearch = provider == Provider.CHATGPT && settings.webSearch.value,
                        place = place(),
                        answerLanguageName = answerLanguage(),
                        profile = settings.about(),
                        live = true,
                        earlier = history,
                    )
                }
                if (provider == Provider.GEMINI) GeminiLiveConversation(
                    open = { setup -> GeminiSocket(liveClient, key, setup) },
                    input = input,
                    instructions = prompt,
                    voice = settings.geminiVoice.value,
                    interrupt = settings.geminiInterrupt.value,
                    followUp = settings.followUp::value,
                    blocked = ::limitMessage,
                    onUsage = usage::add,
                ) else RealtimeConversation(
                    client = liveClient,
                    key = key,
                    model = settings.liveModel.value,
                    instructions = prompt,
                    input = input,
                    searchEnabled = settings.webSearch::value,
                    followUp = settings.followUp::value,
                    lookUp = { question ->
                        if (!settings.webSearch.value || limitMessage() != null) null
                        else (lookUp.reply(listOf(Turn.user(question))) as? Reply.Done)?.text
                    },
                    blocked = ::limitMessage,
                    onUsage = usage::add,
                )
            }
        }
        // Each step of the conversation, for logcat; never the words.
        scope.launch {
            engine.state.map { "${it.phase}${if (it.followUp) " (follow-up)" else ""}" }
                .distinctUntilChanged()
                .collect { Log.d(TAG, it.trim()) }
        }
    }

    /** Route taps through the drive service when it owns the phone recorder. */
    fun talk(input: AudioInput) {
        if (!DriveService.request(input)) startTurn(input)
    }

    private var carTurn = false
    fun disconnect(context: CarContext) {
        if (car !== context) return
        car = null
        if (carTurn) engine.stop()
    }

    fun startTurn(input: AudioInput, wake: Boolean = false, override: Provider? = null) {
        if (engine.state.value.active) return
        val provider = override ?: settings.provider.value
        if (selected.value != provider) {
            engine.newConversation()
            selected.value = provider
        }
        carTurn = input is CarMicInput || (wake && car != null)
        val source = if (wake) CuedInput(input) else input
        val requireFocus = carTurn || wake
        if (settings.usesLive(provider)) {
            val problem = limitMessage()
            val conversation = if (problem == null) liveConversation(provider, source) else null
            // Never reopen a failed Live request as a text session with a different model or quota.
            engine.startLive(listener(input), requireFocus, conversation ?: LiveConversation { _, _ ->
                problem ?: provider.noKeyMessage
            })
        } else {
            engine.start(listener(source), requireFocus)
        }
    }

    /** Listens on [input] in the chosen speech language. */
    fun listener(input: AudioInput, onDevice: () -> Boolean = { true }) =
        SpeechListener(app, input, packs = speechPacks, language = { settings.language.value.locale }, onDevice = onDevice, endWord = settings.endWord::value,
            secondLanguage = { settings.secondLanguage.value?.locale })

    private const val TAG = "Talk2AI"
    private const val LIVE_PING_S = 20L

    /** Exception types and messages down the cause chain. SDK errors carry no request content. */
    private fun causes(e: Throwable): String =
        generateSequence(e) { it.cause }.take(MAX_CAUSES).joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }

    private const val MAX_CAUSES = 4

    /** Why no assistant can be asked right now (the monthly limit), or null. */
    fun limitMessage(): String? = usage.usage.value.limitMessage(settings.monthlyLimitUsd.value, usage.month())
}
