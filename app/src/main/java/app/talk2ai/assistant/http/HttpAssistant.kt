package app.talk2ai.assistant.http

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.AssistantPrompt
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.time.LocalDate

/** How one provider's REST API is spoken: pure, so it is tested without a network. */
interface Protocol {
    val provider: Provider

    fun url(model: AiModel): String

    fun headers(apiKey: String): Map<String, String>

    fun body(system: String, turns: List<Turn>, model: AiModel, webSearch: Boolean): JsonObject

    /** The reply in a successful response. */
    fun parse(body: JsonObject?, model: AiModel): Reply

    /** A short spoken message for a failed response. */
    fun describe(response: JsonResponse): String

    /** Whether a failed response may be because the model can't search and use the app's tools at once. */
    fun retryWithoutSearch(response: JsonResponse): Boolean = false

    /** What to log about a failed response: status and error code only, never the message (it can quote the key). */
    fun errorSummary(response: JsonResponse): String
}

/** Answers through a provider's REST API with the key and model chosen on the phone, read per call. */
class HttpAssistant(
    private val protocol: Protocol,
    private val apiKey: () -> String?,
    private val model: () -> AiModel,
    private val languageName: () -> String,
    private val webSearch: () -> Boolean,
    /** English name of the language to always answer in; null: the language the user speaks. */
    private val answerLanguageName: () -> String? = { null },
    /** What the user told the app about themselves, and how they end a turn. */
    private val about: AssistantPrompt.About = AssistantPrompt.About(),
    /** Where the car is, for the prompt; null when unknown or not shared. */
    private val place: suspend () -> String? = { null },
    private val today: () -> LocalDate = LocalDate::now,
    private val api: JsonApi = JsonApi(),
    private val onError: (String) -> Unit = {},
    private val retryDelayMs: Long = RETRY_DELAY_MS,
) : Assistant {

    override suspend fun reply(history: List<Turn>): Reply {
        val provider = protocol.provider
        val key = apiKey()?.trim()?.takeIf(String::isNotEmpty) ?: return Reply.Failed(provider.noKeyMessage)
        val turns = AssistantPrompt.window(history)
        if (turns.isEmpty()) return Reply.Failed("Nothing to answer")
        val model = model()
        val search = webSearch()
        val system = AssistantPrompt.system(today(), languageName(), search, place(), answerLanguageName(), about.profile(), about.endWord())
        var body = protocol.body(system, turns, model, search)

        var attempt = 0
        while (true) {
            val response = try {
                api.post(protocol.url(model), protocol.headers(key), body)
            } catch (e: IOException) {
                onError("${provider.label} unreachable: ${e.javaClass.simpleName}: ${e.message}")
                return Reply.Failed("Can't reach ${provider.label}. Check the phone's connection")
            }
            if (response.ok) return protocol.parse(response.body, model)
            onError("${provider.label} ${protocol.errorSummary(response)}")
            // Not every model takes web search together with the app's tools: retry without search.
            if (search && attempt == 0 && protocol.retryWithoutSearch(response)) {
                onError("${provider.label}: retrying without web search")
                body = protocol.body(system, turns, model, webSearch = false)
                attempt++
                continue
            }
            if (response.status !in RETRYABLE || ++attempt > MAX_RETRIES) return Reply.Failed(protocol.describe(response))
            delay(retryDelayMs)
        }
    }

    private companion object {
        /** Server trouble is often brief; one more try. Rate limits and quotas aren't retried. */
        val RETRYABLE = setOf(500, 502, 503, 504)
        const val MAX_RETRIES = 1
        const val RETRY_DELAY_MS = 1_000L
    }
}
