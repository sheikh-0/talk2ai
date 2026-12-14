package app.talk2ai.voice

import java.util.Locale

/**
 * The radio word that ends a turn ("over"), so the app doesn't wait for a pause. Recognized in
 * every language the app speaks, since drivers mix them. Pure.
 */
object EndWord {
    /** The end words, lower case; "over" works whatever the language. */
    val WORDS: List<String> = listOf(
        "over", // English, and anyone
        "приём", "прием", // Russian
        "прийом", // Ukrainian
        "עבור", // Hebrew
        "câmbio", "cambio", // Portuguese, Spanish
        "à vous", "a vous", // French
        "kommen", // German
    )

    /** Whether [text] ends with an end word (punctuation and case ignored). */
    fun endsWith(text: String): Boolean {
        val words = text.lowercase(Locale.ROOT).split(SEPARATORS).filter(String::isNotEmpty)
        if (words.isEmpty()) return false
        return WORDS.any { end ->
            val endWords = end.split(' ')
            words.size >= endWords.size && words.takeLast(endWords.size) == endWords
        }
    }

    private val SEPARATORS = Regex("[\\s\\p{Punct}…«»„“”]+")
}
