package app.talk2ai.voice

/** Splits a reply into pieces the text-to-speech engine accepts, at sentence ends where it can. */
object SpokenText {

    data class Part(val text: String, val locale: java.util.Locale)

    /** Switch voices for an embedded address, keeping numbers with the preceding street. */
    fun parts(text: String, preferred: java.util.Locale): List<Part> {
        val parts = mutableListOf<Part>()
        var locale = preferred
        var start = 0
        text.forEachIndexed { index, c ->
            val next = when {
                !c.isLetter() -> return@forEachIndexed
                c in '\u0590'..'\u05ff' -> java.util.Locale.forLanguageTag("he-IL")
                c in '\u0400'..'\u04ff' -> if (preferred.language == "uk") preferred else java.util.Locale.forLanguageTag("ru-RU")
                c in 'A'..'Z' || c in 'a'..'z' -> if (preferred.language in setOf("ru", "uk", "he", "iw")) java.util.Locale.US else preferred
                else -> preferred
            }
            if (locale.language != next.language) {
                val piece = text.substring(start, index).trim()
                if (piece.isNotEmpty()) parts.add(Part(piece, locale))
                start = index
                locale = next
            }
        }
        val tail = text.substring(start).trim()
        if (tail.isNotEmpty()) parts.add(Part(tail, locale))
        return parts
    }

    fun chunks(text: String, maxLength: Int): List<String> {
        require(maxLength > 0)
        val chunks = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > maxLength) {
            val cut = cutPoint(rest, maxLength)
            chunks += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) chunks += rest
        return chunks.filter(String::isNotEmpty)
    }

    /** The last sentence end, else the last space, else a hard cut, within [maxLength]. */
    private fun cutPoint(text: String, maxLength: Int): Int {
        val window = text.substring(0, maxLength)
        val sentence = SENTENCE_END.findAll(window).lastOrNull()?.range?.last?.plus(1)
        if (sentence != null && sentence > 0) return sentence
        val space = window.lastIndexOf(' ')
        return if (space > 0) space else maxLength
    }

    private val SENTENCE_END = Regex("[.!?。！？]+[\"')\\]]*\\s")
}
