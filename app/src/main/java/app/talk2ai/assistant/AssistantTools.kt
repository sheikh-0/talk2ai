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
    data class Navigate(val destination: String) : AssistantAction

    /** Play [query] (song, artist, album or mood) in YouTube Music. */
    data class PlayMusic(val query: String) : AssistantAction

    /** Listen and answer in [language] from now on. */
    data class SetLanguage(val language: SpeechLanguage) : AssistantAction

    /** Answer in [language] whatever the user speaks; null: answer in the language the user speaks. */
    data class SetAnswerLanguage(val language: SpeechLanguage?) : AssistantAction

    data class Remember(val key: String, val value: String) : AssistantAction
    data class Forget(val key: String) : AssistantAction

    /** Stable across R8 builds, without exposing tool arguments. */
    val toolName: String get() = when (this) {
        is Navigate -> AssistantTools.NAVIGATE
        is PlayMusic -> AssistantTools.PLAY_MUSIC
        is SetLanguage -> AssistantTools.SET_LANGUAGE
        is SetAnswerLanguage -> AssistantTools.SET_ANSWER_LANGUAGE
        is Remember -> AssistantTools.REMEMBER
        is Forget -> AssistantTools.FORGET
    }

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
            NAVIGATE -> value.takeIf { it.length <= 280 && it.none(Char::isISOControl) }?.let(AssistantAction::Navigate)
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

    /** What to say when the model called a tool without saying anything. */
    fun spokenFallback(action: AssistantAction): String = when (action) {
        is AssistantAction.Remember -> "Saved."
        is AssistantAction.Forget -> "Forgotten."
        is AssistantAction.Navigate -> action.destination
        is AssistantAction.PlayMusic -> action.query
        is AssistantAction.SetLanguage -> nativeName(action.language)
        is AssistantAction.SetAnswerLanguage -> action.language?.let(::nativeName) ?: "OK"
    }

    private fun nativeName(language: SpeechLanguage): String = language.locale.let { it.getDisplayLanguage(it) }
        .replaceFirstChar { it.titlecase(Locale.ROOT) }
}
