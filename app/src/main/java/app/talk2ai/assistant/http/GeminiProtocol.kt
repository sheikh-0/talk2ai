package app.talk2ai.assistant.http

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.TokenUsage
import app.talk2ai.assistant.Turn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The Gemini API's `generateContent` with an AI Studio key; Google Search grounding for live answers. */
object GeminiProtocol : Protocol {
    override val provider = Provider.GEMINI

    override fun url(model: AiModel) = "https://generativelanguage.googleapis.com/v1beta/models/${model.id}:generateContent"

    override fun headers(apiKey: String) = mapOf("x-goog-api-key" to apiKey)

    override fun body(system: String, turns: List<Turn>, model: AiModel, webSearch: Boolean) = buildJsonObject {
        putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", system) } } }
        putJsonArray("contents") {
            turns.forEach { turn ->
                addJsonObject {
                    put("role", if (turn.role == Turn.Role.USER) "user" else "model")
                    putJsonArray("parts") { addJsonObject { put("text", turn.text) } }
                }
            }
        }
        putJsonObject("generationConfig") {
            // Thinking tokens count against this too.
            put("maxOutputTokens", MAX_OUTPUT_TOKENS)
            putJsonObject("thinkingConfig") { put("thinkingLevel", "low") }
        }
        if (webSearch) putJsonArray("tools") { addJsonObject { putJsonObject("google_search") {} } }
    }

    override fun parse(body: JsonObject?, model: AiModel): Reply {
        if (body?.get("promptFeedback").obj()?.get("blockReason").str() != null) return DECLINED
        val candidate = body?.get("candidates").arr().firstOrNull().obj() ?: return Reply.Failed("Gemini gave no answer")
        val text = candidate["content"].obj()?.get("parts").arr().mapNotNull { it.obj() }
            .filterNot { it["thought"].bool() }
            .mapNotNull { it["text"].str() }
            .joinToString("").trim()
        if (text.isEmpty()) {
            return when (candidate["finishReason"].str()) {
                in BLOCKED -> DECLINED
                "MAX_TOKENS" -> Reply.Failed("Gemini's answer was cut off")
                else -> Reply.Failed("Gemini gave no answer")
            }
        }
        val usage = body?.get("usageMetadata").obj()
        return Reply.Done(
            text,
            TokenUsage(
                inputTokens = (usage?.get("promptTokenCount").long() ?: 0) + (usage?.get("toolUsePromptTokenCount").long() ?: 0),
                // Thinking is billed as output.
                outputTokens = (usage?.get("candidatesTokenCount").long() ?: 0) + (usage?.get("thoughtsTokenCount").long() ?: 0),
                model = model,
                searches = candidate["groundingMetadata"].obj()?.get("webSearchQueries").arr().size,
            ),
        )
    }

    override fun describe(response: JsonResponse): String {
        val reasons = errorReasons(response)
        return when {
            "API_KEY_INVALID" in reasons || response.status == STATUS_UNAUTHORIZED || response.status == STATUS_FORBIDDEN ->
                "The Gemini API key was rejected"
            errorStatus(response) == "FAILED_PRECONDITION" -> "Gemini needs billing turned on for this key in Google AI Studio"
            response.status == STATUS_TOO_MANY -> "Gemini's quota or rate limit was reached. Try again later"
            response.status >= STATUS_SERVER_ERROR -> "Gemini is busy. Try again in a minute"
            else -> "Gemini API error ${response.status}"
        }
    }

    override fun errorSummary(response: JsonResponse) =
        "HTTP ${response.status} ${errorStatus(response) ?: ""} ${errorReasons(response).joinToString(",")}".trim()

    private fun errorStatus(response: JsonResponse): String? = response.body?.get("error").obj()?.get("status").str()

    private fun errorReasons(response: JsonResponse): List<String> =
        response.body?.get("error").obj()?.get("details").arr().mapNotNull { it.obj()?.get("reason").str() }

    private val DECLINED = Reply.Failed("Gemini declined to answer that")
    private val BLOCKED = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")
    private const val MAX_OUTPUT_TOKENS = 4_000
}
