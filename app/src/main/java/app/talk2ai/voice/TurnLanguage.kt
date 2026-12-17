package app.talk2ai.voice

import app.talk2ai.settings.SpeechLanguage
import java.util.Locale

/** The command's language, not an embedded address or the last word of the turn. */
internal class TurnLanguage(private val primary: SpeechLanguage, private val other: SpeechLanguage?) {
    private var detected: SpeechLanguage? = null

    fun detect(tag: String, confident: Boolean) {
        if (!confident || detected != null) return
        val language = Locale.forLanguageTag(tag).language
        detected = listOfNotNull(primary, other).firstOrNull { it.locale.language == language }
    }

    fun resolve(text: String): SpeechLanguage {
        if (other == null) return primary
        // When scripts differ, a transcribed opening word is stronger evidence than a late
        // language detection callback from the street name. Latin pairs need Android's hint.
        val first = text.firstOrNull(Char::isLetter)
        if (first != null && script(primary) != script(other)) {
            val actual = Character.UnicodeScript.of(first.code)
            if (script(primary) == actual) return primary
            if (script(other) == actual) return other
        }
        return detected ?: primary
    }

    private fun script(language: SpeechLanguage) = when (language) {
        SpeechLanguage.HEBREW -> Character.UnicodeScript.HEBREW
        SpeechLanguage.RUSSIAN, SpeechLanguage.UKRAINIAN -> Character.UnicodeScript.CYRILLIC
        else -> Character.UnicodeScript.LATIN
    }
}
