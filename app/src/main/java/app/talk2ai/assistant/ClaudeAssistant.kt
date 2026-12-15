package app.talk2ai.assistant

import com.anthropic.client.AnthropicClientAsync
import com.anthropic.client.okhttp.AnthropicOkHttpClientAsync
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.WebSearchTool20260318
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.Duration
import java.time.LocalDate

/** Answers through the Claude API with the key and model chosen on the phone, both read per call. */
class ClaudeAssistant(
    private val apiKey: () -> String?,
    private val model: () -> AiModel,
    /** English name of the speech language, for the system prompt. */
    private val languageName: () -> String,
    private val webSearch: () -> Boolean,
    /** English name of the language to always answer in; null: the language the user speaks. */
    private val answerLanguageName: () -> String? = { null },
    /** What the user told the app about themselves, and how they end a turn. */
    private val about: AssistantPrompt.About = AssistantPrompt.About(),
    /** Where the car is, for the prompt; null when unknown or not shared. */
    private val place: suspend () -> String? = { null },
    private val today: () -> LocalDate = LocalDate::now,
    /** Client setup and request building run here, never on the main thread. */
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    /** Reports why a call failed, for logcat. Injected so this class stays free of android.*. */
    private val onError: (Throwable) -> Unit = {},
) : Assistant {

    private var cached: Pair<String, AnthropicClientAsync>? = null

    override suspend fun reply(history: List<Turn>): Reply = withContext(worker) { replyNow(history) }

    private suspend fun replyNow(history: List<Turn>): Reply {
        val key = apiKey()?.trim()?.takeIf(String::isNotEmpty) ?: return Reply.Failed(Provider.CLAUDE.noKeyMessage)
        val turns = AssistantPrompt.window(history)
        if (turns.isEmpty()) return Reply.Failed("Nothing to answer")

        val model = model()
        val client = clientFor(key)
        var params = params(turns, model, webSearch(), place())
        var spent = TokenUsage(0, 0, model)
        repeat(MAX_RESUMES + 1) {
            val message = try {
                send(client, params)
            } catch (e: AnthropicException) {
                onError(e)
                return Reply.Failed(describe(e))
            }
            spent = spent.plus(message, model)
            // A search turn can pause on the server's step limit: send it back as it is to resume.
            if (message.stopReason().orElse(null) != StopReason.PAUSE_TURN) return interpret(message, spent)
            params = params.toBuilder()
                .addMessage(message.toParam())
                .apply { message.container().ifPresent { container(it.id()) } }
                .build()
        }
        return Reply.Failed("Claude took too long searching")
    }

    private suspend fun send(client: AnthropicClientAsync, params: MessageCreateParams): Message {
        val future = client.messages().create(params)
        return try {
            future.await()
        } catch (e: CancellationException) {
            future.cancel(true) // stopped by the user: drop the HTTP call too
            throw e
        }
    }

    private fun TokenUsage.plus(message: Message, model: AiModel): TokenUsage {
        val usage = message.usage()
        return TokenUsage(
            inputTokens = inputTokens + usage.inputTokens(),
            outputTokens = outputTokens + usage.outputTokens(),
            model = model,
            searches = searches + usage.serverToolUse().map { it.webSearchRequests().toInt() }.orElse(0),
        )
    }

    private fun interpret(message: Message, usage: TokenUsage): Reply {
        if (message.stopReason().orElse(null) == StopReason.REFUSAL) return Reply.Failed("Claude declined to answer that")
        val text = message.content().mapNotNull { block -> block.text().orElse(null)?.text() }.joinToString("").trim()
        val actions = message.content().mapNotNull { block -> block.toolUse().orElse(null) }.mapNotNull { call ->
            AssistantTools.action(call.name(), toJson(call._input()))
        }
        if (actions.isNotEmpty() && message.stopReason().orElse(null) != StopReason.TOOL_USE) {
            return Reply.Failed("Claude didn't finish the action")
        }
        return Reply.Done.of(text, actions, usage) ?: Reply.Failed("Claude gave no answer")
    }

    /** A tool call's input as kotlinx JSON, through its JSON text. */
    private fun toJson(input: JsonValue): JsonObject? = runCatching {
        Json.parseToJsonElement(JSON_MAPPER.writeValueAsString(input)) as? JsonObject
    }.getOrNull()

    private fun tool(spec: AssistantTools.Spec): Tool {
        val param = AssistantTools.schema(spec)["properties"]!!.jsonObject.getValue(spec.param.name)
        val properties = Tool.InputSchema.Properties.builder()
            .putAdditionalProperty(spec.param.name, JsonValue.fromJsonNode(JSON_MAPPER.readTree(param.toString())))
            .build()
        return Tool.builder()
            .name(spec.name)
            .description(spec.description)
            .inputSchema(Tool.InputSchema.builder().properties(properties).required(listOf(spec.param.name)).build())
            .build()
    }

    private fun params(turns: List<Turn>, model: AiModel, search: Boolean, place: String?): MessageCreateParams =
        MessageCreateParams.builder()
            .model(model.id)
            .maxTokens(MAX_TOKENS)
            .system(AssistantPrompt.system(today(), languageName(), search, place, answerLanguageName(), about.profile(), about.endWord()))
            // Low effort: a spoken answer should start quickly.
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
            .apply {
                if (search) addTool(WebSearchTool20260318.builder().maxUses(MAX_SEARCHES).build())
                AssistantTools.ALL.forEach { addTool(tool(it)) }
                turns.forEach { turn ->
                    when (turn.role) {
                        Turn.Role.USER -> addUserMessage(turn.text)
                        Turn.Role.ASSISTANT -> addAssistantMessage(turn.text)
                    }
                }
                // If a safety classifier declines, the server retries on a fallback model.
                if (model.serverFallback) {
                    putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
                    putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                }
            }
            .build()

    @Synchronized
    private fun clientFor(key: String): AnthropicClientAsync {
        cached?.let { (cachedKey, client) -> if (cachedKey == key) return client else client.close() }
        return AnthropicOkHttpClientAsync.builder()
            .apiKey(key)
            .timeout(Duration.ofSeconds(TIMEOUT_SEC))
            .maxRetries(MAX_RETRIES)
            .build()
            .also { cached = key to it }
    }

    private fun describe(e: AnthropicException): String = when (e) {
        is UnauthorizedException, is PermissionDeniedException -> "The Anthropic API key was rejected"
        is RateLimitException -> "Claude's rate limit was reached. Try again in a minute"
        is OverloadedException, is InternalServerException -> "Claude is busy. Try again in a minute"
        is BadRequestException -> if (e.message?.contains("credit balance", ignoreCase = true) == true) {
            "The Anthropic account is out of credit"
        } else {
            "Claude API error ${e.statusCode()}"
        }
        is AnthropicServiceException -> "Claude API error ${e.statusCode()}"
        is AnthropicIoException -> "Can't reach Claude. Check the phone's connection"
        else -> e.message ?: e.javaClass.simpleName
    }

    companion object {
        /** Searches per answer: enough for a follow-up search, not a research session. */
        private const val MAX_SEARCHES = 3L
        private const val MAX_RESUMES = 2
        private const val MAX_TOKENS = 4_000L
        private const val TIMEOUT_SEC = 60L
        private const val MAX_RETRIES = 2
        private const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
        private val JSON_MAPPER = com.anthropic.core.jsonMapper()
    }
}
