package app.talk2ai.assistant.http

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.AssistantTools
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.TokenUsage
import app.talk2ai.assistant.Turn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** OpenAI's Responses API (`POST /v1/responses`), stateless: the whole conversation each time. */
object OpenAiProtocol : Protocol {
    override val provider = Provider.CHATGPT

    override fun url(model: AiModel) = "https://api.openai.com/v1/responses"

    override fun headers(apiKey: String) = mapOf("Authorization" to "Bearer $apiKey")

    override fun body(system: String, turns: List<Turn>, model: AiModel, webSearch: Boolean) = buildJsonObject {
        put("model", model.id)
        put("instructions", system)
        putJsonArray("input") {
            turns.forEach { turn ->
                addJsonObject {
                    put("role", if (turn.role == Turn.Role.USER) "user" else "assistant")
                    put("content", turn.text)
                }
            }
        }
        // Reasoning tokens count against this too, so it is far above a spoken reply's length.
        put("max_output_tokens", MAX_OUTPUT_TOKENS)
        putJsonObject("reasoning") { put("effort", "low") }
        putJsonArray("tools") {
            AssistantTools.ALL.forEach { spec ->
                addJsonObject {
                    put("type", "function")
                    put("name", spec.name)
                    put("description", spec.description)
                    put("parameters", AssistantTools.schema(spec))
                    put("strict", true)
                }
            }
            if (webSearch) addJsonObject { put("type", "web_search") }
        }
        put("store", false)
    }

    override fun parse(body: JsonObject?, model: AiModel): Reply {
        val output = body?.get("output").arr().mapNotNull { it.obj() }
        val parts = output.filter { it["type"].str() == "message" }.flatMap { it["content"].arr() }.mapNotNull { it.obj() }
        if (parts.any { it["type"].str() == "refusal" }) return Reply.Failed("ChatGPT declined to answer that")
        val text = parts.filter { it["type"].str() == "output_text" }.mapNotNull { it["text"].str() }.joinToString("").trim()
        val calls = output.filter { it["type"].str() == "function_call" }
        if (calls.isNotEmpty() && (body?.get("status").str() != "completed" ||
                calls.any { it["status"].str()?.let { status -> status != "completed" } == true })) {
            return Reply.Failed("ChatGPT stopped before finishing the action")
        }
        val actions = output.filter { it["type"].str() == "function_call" }.mapNotNull { call ->
            val args = call["arguments"].str()?.let { runCatching { Json.parseToJsonElement(it).obj() }.getOrNull() }
            call["name"].str()?.let { AssistantTools.action(it, args) }
        }
        if (text.isEmpty() && actions.isEmpty()) {
            val cutOff = body?.get("status").str() == "incomplete"
            return Reply.Failed(if (cutOff) "ChatGPT's answer was cut off" else "ChatGPT gave no answer")
        }
        val usage = body?.get("usage").obj()
        return Reply.Done(
            text.ifEmpty { actions.joinToString(". ") { AssistantTools.spokenFallback(it) } },
            actions = actions,
            usage = TokenUsage(
                inputTokens = usage?.get("input_tokens").long() ?: 0,
                outputTokens = usage?.get("output_tokens").long() ?: 0,
                model = model,
                searches = output.count { it["type"].str() == "web_search_call" },
            ),
        )
    }

    override fun describe(response: JsonResponse): String = when {
        response.status == STATUS_UNAUTHORIZED -> "The OpenAI API key was rejected"
        response.status == STATUS_TOO_MANY && errorCode(response) in OUT_OF_CREDIT -> "The OpenAI account is out of credit"
        response.status == STATUS_TOO_MANY -> "ChatGPT's rate limit was reached. Try again in a minute"
        response.status >= STATUS_SERVER_ERROR -> "ChatGPT is busy. Try again in a minute"
        else -> "ChatGPT API error ${response.status}"
    }

    override fun errorSummary(response: JsonResponse) = "HTTP ${response.status} ${errorCode(response) ?: ""}".trim()

    private fun errorCode(response: JsonResponse): String? =
        response.body?.get("error").obj()?.let { it["code"].str() ?: it["type"].str() }

    private val OUT_OF_CREDIT = setOf("insufficient_quota", "credit_balance_exhausted")
    private const val MAX_OUTPUT_TOKENS = 4_000
}

internal const val STATUS_BAD_REQUEST = 400
internal const val STATUS_UNAUTHORIZED = 401
internal const val STATUS_FORBIDDEN = 403
internal const val STATUS_TOO_MANY = 429
internal const val STATUS_SERVER_ERROR = 500
