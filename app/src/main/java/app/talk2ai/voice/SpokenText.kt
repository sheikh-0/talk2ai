package app.talk2ai.voice

/** Splits a reply into pieces the text-to-speech engine accepts, at sentence ends where it can. */
object SpokenText {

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
