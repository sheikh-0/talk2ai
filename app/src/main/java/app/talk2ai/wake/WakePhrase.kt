package app.talk2ai.wake

import app.talk2ai.assistant.Provider
import kotlinx.serialization.json.*

/** Only complete phrases are accepted. Never guess a provider from one name or a partial. */
enum class WakePhrase(val provider: Provider?, vararg val phrases: String) {
    DEFAULT(null, "hey jarvis"),
    CLAUDE(Provider.CLAUDE, "yo claude"),
    DOT(Provider.DOT, "yo dot"),
    GEMINI(Provider.GEMINI, "yo gemini"),
    CHATGPT(Provider.CHATGPT, "yo chat", "yo chat g p t", "yo g p t");

    companion object {
        val grammar = JsonArray((entries.flatMap { it.phrases.toList() } + "[unk]").map(::JsonPrimitive)).toString()

        fun match(json: String, named: Boolean): WakePhrase? {
            val result = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
            val words = (result["result"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
            if (words.size !in 2..5 || words.any { ((it["conf"] as? JsonPrimitive)?.doubleOrNull ?: 0.0) < 0.75 }) return null
            val phrase = words.joinToString(" ") { (it["word"] as? JsonPrimitive)?.contentOrNull.orEmpty() }
            return entries.firstOrNull { (named || it == DEFAULT) && phrase in it.phrases }
        }
    }
}
