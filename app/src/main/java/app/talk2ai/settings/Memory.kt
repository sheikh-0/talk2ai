package app.talk2ai.settings

import kotlinx.serialization.json.*

/** Only user-requested facts. Keys are stable across languages and corrections replace the old value. */
object Memory {
    fun key(raw: String) = raw.trim().lowercase().replace(Regex("\\s+"), " ")
    fun validKey(key: String) = key.length in 1..48 && key.none { it in "=<>\r\n" }
    fun validValue(value: String) = value.length in 1..240 && value.none { it in "<>\r\n" }
    const val MAX_FACTS = 32

    fun encode(facts: Map<String, String>) = buildJsonObject { facts.forEach { (k, v) -> put(k, v) } }.toString()

    fun decode(raw: String): Map<String, String> = runCatching {
        Json.parseToJsonElement(raw).jsonObject.mapValues { it.value.jsonPrimitive.content }
    }.getOrDefault(emptyMap())

    fun describe(profile: String, facts: Map<String, String>) = buildString {
        append(profile)
        if (facts.isNotEmpty()) {
            append("\nSaved facts (these supersede older values):\n")
            append(encode(facts))
        }
    }.trim()
}
