package app.talk2ai.assistant

/** Who answers. Each has its own API key and models; the user picks one on the phone. */
enum class Provider(
    val label: String,
    val company: String,
    /** Where to create a key, as shown on the phone. */
    val keySite: String,
) {
    CLAUDE("Claude", "Anthropic", "console.anthropic.com"),
    CHATGPT("ChatGPT", "OpenAI", "platform.openai.com"),
    GEMINI("Gemini", "Google", "aistudio.google.com"),
    ;

    val noKeyMessage: String get() = "Add $article $company API key in the phone app"

    private val article: String get() = if (company.first() in "AEIOU") "an" else "a"

    companion object {
        val DEFAULT = CLAUDE

        fun byName(name: String?): Provider? = entries.firstOrNull { it.name == name }
    }
}
