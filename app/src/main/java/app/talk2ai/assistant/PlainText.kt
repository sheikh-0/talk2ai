package app.talk2ai.assistant

/**
 * Makes a reply fit for text-to-speech and the car screen. Models are told to write plain
 * speech, but answers built from web results can still carry citations, links and markdown.
 */
object PlainText {

    fun clean(text: String): String = text
        .replace(CITATION, "")
        .replace(LINK) { it.groupValues[1] }
        .replace(URL, "")
        .replace(HEADING, "")
        .replace(BULLET, "")
        .replace(EMPHASIS, "")
        .replace(SPACES, " ")
        .replace(SPACE_BEFORE_PUNCTUATION) { it.groupValues[1] }
        .lines().joinToString("\n") { it.trim() }
        .replace(BLANK_LINES, "\n\n")
        .trim()

    /** "([site](url))": a source citation in parentheses, dropped whole. */
    private val CITATION = Regex("""\s*\(\s*\[[^\]]*]\([^)]*\)\s*\)""")

    /** "[text](url)": keeps the text. */
    private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
    private val URL = Regex("""https?://\S+""")
    private val HEADING = Regex("""(?m)^\s{0,3}#{1,6}\s+""")
    private val BULLET = Regex("""(?m)^\s*(?:[-*•]|\d+[.)])\s+""")
    private val EMPHASIS = Regex("""\*{1,3}|_{2,3}|`+""")
    private val SPACES = Regex("""[ \t]{2,}""")
    private val SPACE_BEFORE_PUNCTUATION = Regex("""\s+([.,;:!?])""")
    private val BLANK_LINES = Regex("""\n{3,}""")
}
