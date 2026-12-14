package app.talk2ai.assistant.slack

import app.talk2ai.assistant.PlainText

/** Turns Slack's message markup into plain text for reading aloud. */
object SlackText {
    fun spoken(text: String): String = PlainText.clean(
        text
            .replace(LABELLED_LINK, "$1")
            .replace(BARE_LINK, "")
            .replace(EMOJI, "")
            .replace(STRIKE, "$1")
            .replace(ITALIC, "$1")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&"),
    )

    /** `<https://x|label>`, `<#C123|general>`, `<@U123|ann>` keep their label. */
    private val LABELLED_LINK = Regex("""<[^<>|]+\|([^<>]+)>""")

    /** `<https://x>`, `<@U123>` and other unlabelled references say nothing useful aloud. */
    private val BARE_LINK = Regex("""<[^<>]+>""")
    private val EMOJI = Regex(""":[a-z0-9_+-]+:""")
    private val STRIKE = Regex("""~([^~\n]+)~""")
    private val ITALIC = Regex("""(?<![\w])_([^_\n]+)_(?![\w])""")
}
