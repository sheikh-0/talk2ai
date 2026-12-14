package app.talk2ai.assistant.slack

/** Which Slack notifications come from the user's dot. Pure, so it can be tested on the JVM. */
object DotNotification {
    const val SLACK_PACKAGE = "com.Slack"

    /**
     * Whether a notification titled [titles] (title, conversation title) comes from the dot known
     * by [names]. Names are compared without case or punctuation ("pseifer-dot" is "pseiferdot");
     * short names such as "Dot" are used only when there is nothing longer, so a person called
     * Dotan doesn't count.
     */
    fun matches(titles: List<String?>, names: List<String>): Boolean {
        val wanted = names.map(::normalize).filter(String::isNotEmpty)
        val usable = wanted.filter { it.length >= MIN_NAME }.ifEmpty { wanted }
        return titles.filterNotNull().map(::normalize).any { title -> usable.any { it in title } }
    }

    private fun normalize(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

    private const val MIN_NAME = 5
}
