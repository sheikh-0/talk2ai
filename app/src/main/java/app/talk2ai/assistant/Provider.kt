package app.talk2ai.assistant

/** Who answers. Each has its own key; the user can select a default from either screen. */
enum class Provider(
    val label: String,
    val company: String,
    /** Where to create a key, as shown on the phone. */
    val keySite: String,
    /** What the key is called. */
    val keyName: String = "API key",
    /**
     * Billed per token through the user's key, so it has models to choose from, web search,
     * and counts toward the monthly limit. Dot runs on the user's ChatGPT plan instead.
     */
    val metered: Boolean = true,
) {
    CLAUDE("Claude", "Anthropic", "console.anthropic.com"),
    CHATGPT("ChatGPT", "OpenAI", "platform.openai.com"),
    GEMINI("Gemini", "Google", "aistudio.google.com"),

    /** The user's ChatGPT dot, reached by direct message in Slack. */
    DOT("Dot", "Slack", "api.slack.com/apps", keyName = "user token", metered = false),
    ;

    val noKeyMessage: String get() = "Add $article $company $keyName in the phone app"

    private val article: String get() = if (company.first() in "AEIOU") "an" else "a"

    companion object {
        val DEFAULT = CLAUDE

        fun byName(name: String?): Provider? = entries.firstOrNull { it.name == name }
    }
}
