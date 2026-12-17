package app.talk2ai.assistant

import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.settings.Memory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale

/** Something the assistant asked the app to do, besides answering. */
sealed interface AssistantAction {
    /** Start turn-by-turn navigation (Waze or Google Maps) to [destination], a full address or place name. */
    data class Navigate(val destination: String, val waze: Boolean = false) : AssistantAction

    data class Contact(val operation: Operation, val name: String = "", val body: String = "") : AssistantAction
    enum class Operation { PHONE, WHATSAPP, SMS, REPLY, READ }

    /** Play [query] (song, artist, album or mood) in YouTube Music. */
    data class PlayMusic(val query: String) : AssistantAction

    /** Listen and answer in [language] from now on. */
    data class SetLanguage(val language: SpeechLanguage) : AssistantAction

    /** Answer in [language] whatever the user speaks; null: answer in the language the user speaks. */
    data class SetAnswerLanguage(val language: SpeechLanguage?) : AssistantAction

    data class Remember(val key: String, val value: String) : AssistantAction
    data class Forget(val key: String) : AssistantAction

    enum class Kind { CONTACT, NAVIGATE, PLAY_MUSIC, SET_LANGUAGE, SET_ANSWER_LANGUAGE, REMEMBER, FORGET }
    /** Stable across R8 builds, without exposing tool arguments. */
    val kind: Kind get() = when (this) {
        is Contact -> Kind.CONTACT
        is Navigate -> Kind.NAVIGATE
        is PlayMusic -> Kind.PLAY_MUSIC
        is SetLanguage -> Kind.SET_LANGUAGE
        is SetAnswerLanguage -> Kind.SET_ANSWER_LANGUAGE
        is Remember -> Kind.REMEMBER
        is Forget -> Kind.FORGET
    }

    val toolName: String get() = kind.name.lowercase(Locale.ROOT)

    /** A change of settings, which takes effect before the reply is spoken. */
    val isSetting: Boolean get() = this is SetLanguage || this is SetAnswerLanguage || this is Remember || this is Forget
}

/**
 * The tools the model may call, in one place for every provider: names, descriptions and JSON
 * schemas, and the mapping of a call back to an [AssistantAction]. A call is final: the app runs
 * it after saying the reply, and the model gets no tool result back.
 */
object AssistantTools {
    data class Param(val name: String, val description: String, val values: List<String>? = null)

    data class Spec(val name: String, val description: String, val param: Param)

    const val REMEMBER = "remember"
    const val FORGET = "forget"
    const val CALL = "call_contact"
    const val WHATSAPP_CALL = "whatsapp_call"
    const val SMS = "compose_sms"
    const val REPLY = "reply_message"
    const val READ = "read_message"
    const val WAZE = "navigate_waze"
    const val NAVIGATE = "navigate"
    const val PLAY_MUSIC = "play_music"
    const val SET_LANGUAGE = "set_language"
    const val SET_ANSWER_LANGUAGE = "set_answer_language"

    /** set_answer_language's value for "answer in the language I speak". */
    const val SAME = "same"

    val ALL = listOf(
        Spec(
            NAVIGATE,
            "Start turn-by-turn navigation in the car's navigation app (Waze or Google Maps) to a destination. " +
                "Use it whenever the user wants to go, drive or be taken somewhere.",
            Param(
                "destination",
                "The destination as the navigation app should search for it: a full street address with " +
                    "house number and town, or a specific place name with its town, spelled in the local " +
                    "language of that place (for example 'Rua Augusta 100, Lisboa'), never transliterated.",
            ),
        ),
        Spec(WAZE, "Navigate when the driver explicitly requests Waze.", Param("destination", "Local spelling of the full destination.")),
        Spec(CALL, "Request a regular phone call to a saved contact.", Param("name", "Contact name in original script.")),
        Spec(WHATSAPP_CALL, "Request a WhatsApp voice call. Never substitute a phone call.", Param("name", "Contact name in its original script. Do not translate names.")),
        Spec(SMS, "Prepare a text to a contact for review in the SMS app.", Param("draft", "Contact name then | then the exact SMS text in the requested language.")),
        Spec(REPLY, "Reply to the latest displayed incoming WhatsApp or SMS notification only. Never infer the recipient.", Param("body", "Only the dictated reply, translated if explicitly requested. Preserve emojis.")),
        Spec(READ, "Read the latest message aloud locally.", Param("which", "Always latest.", listOf("latest"))),
        Spec(REMEMBER, "Save or replace one lasting fact only when the driver explicitly asks. Never store credentials.",
            Param("fact", "One key=value pair. Use stable keys like home, work, name or music. Preserve addresses in local script.")),
        Spec(FORGET, "Delete one saved fact only when the driver explicitly asks to forget it.",
            Param("key", "Exact saved key, for example work.")),
        Spec(
            PLAY_MUSIC,
            "Play music in YouTube Music: a song, artist, album, genre or mood.",
            Param("query", "What to search for in YouTube Music, e.g. 'Queen Bohemian Rhapsody' or 'relaxing jazz'."),
        ),
        Spec(
            SET_LANGUAGE,
            "Switch the language the user speaks, and hears answers in, when the user asks to change language. " +
                "Speech recognition listens in this language from the next question on.",
            Param("language", "The language to switch to.", SpeechLanguage.entries.map { it.tag }),
        ),
        Spec(
            SET_ANSWER_LANGUAGE,
            "Switch only the language of your spoken answers, when the user wants to keep speaking one language " +
                "but hear answers in another. '$SAME' answers in the language the user speaks again.",
            Param("language", "The language to answer in, or '$SAME'.", SpeechLanguage.entries.map { it.tag } + SAME),
        ),
    )

    /** JSON Schema for [spec]'s arguments: one required string, nothing else. */
    fun schema(spec: Spec): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject(spec.param.name) {
                put("type", "string")
                put("description", spec.param.description)
                spec.param.values?.let { values -> putJsonArray("enum") { values.forEach { add(JsonPrimitive(it)) } } }
            }
        }
        putJsonArray("required") { add(JsonPrimitive(spec.param.name)) }
        put("additionalProperties", false)
    }

    /** The action for a call of tool [name] with [args]; null for an unknown tool or a missing argument. */
    fun action(name: String, args: JsonObject?): AssistantAction? {
        val spec = ALL.firstOrNull { it.name == name } ?: return null
        val value = (args?.get(spec.param.name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
            ?: return null
        return when (name) {
            REMEMBER -> {
                val key = Memory.key(value.substringBefore('='))
                val fact = value.substringAfter('=', "").trim()
                if (Memory.validKey(key) && Memory.validValue(fact)) AssistantAction.Remember(key, fact) else null
            }
            FORGET -> Memory.key(value).takeIf(Memory::validKey)?.let(AssistantAction::Forget)
            NAVIGATE, WAZE -> value.takeIf { it.length <= 280 && it.none(Char::isISOControl) }
                ?.let { AssistantAction.Navigate(it, name == WAZE) }
            CALL, WHATSAPP_CALL -> contact(if (name == CALL) AssistantAction.Operation.PHONE else AssistantAction.Operation.WHATSAPP, value)
            SMS -> contact(AssistantAction.Operation.SMS, value.substringBefore('|'), value.substringAfter('|', ""))
            REPLY -> contact(AssistantAction.Operation.REPLY, body = value)
            READ -> if (value == "latest") AssistantAction.Contact(AssistantAction.Operation.READ) else null
            PLAY_MUSIC -> AssistantAction.PlayMusic(value)
            SET_LANGUAGE -> SpeechLanguage.byTag(value)?.let(AssistantAction::SetLanguage)
            SET_ANSWER_LANGUAGE -> if (value == SAME) {
                AssistantAction.SetAnswerLanguage(null)
            } else {
                SpeechLanguage.byTag(value)?.let(AssistantAction::SetAnswerLanguage)
            }
            else -> null
        }
    }

    internal fun contact(operation: AssistantAction.Operation, name: String = "", body: String = ""): AssistantAction.Contact? {
        if (operation != AssistantAction.Operation.REPLY && name.isBlank()) return null
        if (operation in listOf(AssistantAction.Operation.SMS, AssistantAction.Operation.REPLY) && body.isBlank()) return null
        if (name.length > 100 || body.length > 1000 || (name + body).any { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) return null
        return AssistantAction.Contact(operation, name.trim(), body.trim())
    }

    /** What to say when the model called a tool without saying anything. */
    fun spokenFallback(action: AssistantAction): String = when (action) {
        is AssistantAction.Remember -> "Saved."
        is AssistantAction.Forget -> "Forgotten."
        is AssistantAction.Contact -> "Checking on your phone."
        is AssistantAction.Navigate -> action.destination
        is AssistantAction.PlayMusic -> action.query
        is AssistantAction.SetLanguage -> nativeName(action.language)
        is AssistantAction.SetAnswerLanguage -> action.language?.let(::nativeName) ?: "OK"
    }

    private fun nativeName(language: SpeechLanguage): String = language.locale.let { it.getDisplayLanguage(it) }
        .replaceFirstChar { it.titlecase(Locale.ROOT) }
}
