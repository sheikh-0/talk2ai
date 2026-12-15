package app.talk2ai

import android.content.ComponentName
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import app.talk2ai.live.RealtimeConversation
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
    lateinit var settings: TalkSettings
        private set
    lateinit var usage: ApiUsageStore
        private set
    lateinit var engine: TalkEngine
        private set
    lateinit var location: PhoneLocation
        private set

    /** Builds a ChatGPT voice-mode conversation on a microphone; set up in [init]. */
    private lateinit var liveConversation: (AudioInput) -> RealtimeConversation?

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
                navigator = Navigator(app) { car },
                music = MusicPlayer(app, ComponentName(app, SlackReplyListener::class.java)),
                search = YouTubeMusicSearch(api),
            ),
        )
        // ChatGPT's voice mode looks things up through the text model, which can search the web.
        val lookUp = UsageRecordingAssistant(TracingAssistant(http(OpenAiProtocol)), usage::add)
        val liveClient = OkHttpClient.Builder().pingInterval(LIVE_PING_S, TimeUnit.SECONDS).build()
        liveConversation = { input ->
            settings.apiKey(Provider.CHATGPT)?.takeIf(String::isNotBlank)?.let { key ->
                RealtimeConversation(
                    client = liveClient,
                    key = key,
                    model = settings.liveModel.value,
                    instructions = { history ->
                        AssistantPrompt.system(
                            today = LocalDate.now(),
                            languageName = language(),
                            webSearch = settings.webSearch.value,
                            place = place(),
                            answerLanguageName = answerLanguage(),
                            profile = settings.about(),
                            live = true,
                            earlier = history,
                        )
                    },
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

    /**
     * Starts a conversation on [input]: in ChatGPT's voice mode when it's chosen and can run (a key,
     * money left this month), else by listening and reading answers aloud, which also explains
     * what's missing.
     */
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
        val live = provider == Provider.CHATGPT && settings.liveVoice.value && limitMessage() == null
        val conversation = if (live) liveConversation(source) else null
        val requireFocus = carTurn || wake
        if (conversation != null) engine.startLive(listener(input), requireFocus, conversation)
        else engine.start(listener(source), requireFocus)
    }

    /** Listens on [input] in the chosen speech language. */
    fun listener(input: AudioInput, onDevice: () -> Boolean = { true }) =
        SpeechListener(app, input, language = { settings.language.value.locale }, onDevice = onDevice, endWord = settings.endWord::value,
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
