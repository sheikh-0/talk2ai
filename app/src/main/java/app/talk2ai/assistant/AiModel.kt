package app.talk2ai.assistant

/**
 * The models offered on the phone, three per metered provider, with list prices for the cost estimate
 * (USD per million tokens and per web search, checked 2026-12 on each vendor's pricing page).
 * Gemini's first 5,000 searches a month are free; the estimate counts them anyway.
 */
enum class AiModel(
    val provider: Provider,
    val id: String,
    val label: String,
    val shortLabel: String,
    val tier: Tier,
    val inputUsdPerMTok: Double,
    val outputUsdPerMTok: Double,
    val usdPerSearch: Double,
    /** Claude only: whether the server retries a safety refusal on a fallback model (Haiku has none). */
    val serverFallback: Boolean = false,
    /** Live voice prices here are for audio tokens. */
    val live: Boolean = false,
) {
    CLAUDE_OPUS(Provider.CLAUDE, "claude-opus-5-5", "Claude Opus 5.5", "Opus", Tier.BEST, 4.0, 20.0, CLAUDE_SEARCH, serverFallback = true),
    CLAUDE_SONNET(Provider.CLAUDE, "claude-sonnet-5-5", "Claude Sonnet 5.5", "Sonnet", Tier.BALANCED, 2.0, 10.0, CLAUDE_SEARCH, serverFallback = true),
    CLAUDE_HAIKU(Provider.CLAUDE, "claude-haiku-5-5", "Claude Haiku 5.5", "Haiku", Tier.CHEAPEST, 0.10, 0.50, CLAUDE_SEARCH),
    GPT_ASTRA(Provider.CHATGPT, "gpt-6.3-astra", "GPT-6.3 Astra", "Astra", Tier.BEST, 8.0, 40.0, OPENAI_SEARCH),
    GPT_SOL(Provider.CHATGPT, "gpt-6.2-sol", "GPT-6.2 Sol", "Sol", Tier.BALANCED, 2.0, 10.0, OPENAI_SEARCH),
    GPT_LUNA(Provider.CHATGPT, "gpt-6-luna", "GPT-6 Luna", "Luna", Tier.CHEAPEST, 0.10, 0.50, OPENAI_SEARCH),
    GPT_REALTIME(Provider.CHATGPT, "gpt-realtime-2.1", "GPT Realtime 2.1", "Realtime", Tier.BEST, 32.0, 64.0, 0.0, live = true),
    GPT_REALTIME_MINI(Provider.CHATGPT, "gpt-realtime-2.1-mini", "GPT Realtime 2.1 mini", "Realtime mini", Tier.CHEAPEST, 10.0, 20.0, 0.0, live = true),
    GEMINI_LIVE(Provider.GEMINI, "gemini-4-live", "Gemini 4 Live", "Live", Tier.BALANCED, 3.0, 12.0, 0.0, live = true),
    GEMINI_CARBON(Provider.GEMINI, "gemini-4-carbon", "Gemini 4 Carbon", "Carbon", Tier.BEST, 4.0, 20.0, GEMINI_SEARCH),
    GEMINI_HYDROGEN(Provider.GEMINI, "gemini-4-hydrogen", "Gemini 4 Hydrogen", "Hydrogen", Tier.BALANCED, 1.5, 7.5, GEMINI_SEARCH),
    GEMINI_FLASH_LITE(Provider.GEMINI, "gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite", "Flash-Lite", Tier.CHEAPEST, 0.25, 1.50, GEMINI_SEARCH),

    /** Dot chooses its own model, on the user's ChatGPT plan: nothing to pick or price here. */
    DOT(Provider.DOT, "dot", "Dot", "Dot", Tier.BEST, 0.0, 0.0, 0.0),
    ;

    enum class Tier { BEST, BALANCED, CHEAPEST }

    fun costUsd(inputTokens: Long, outputTokens: Long, searches: Int = 0): Double =
        (inputTokens * inputUsdPerMTok + outputTokens * outputUsdPerMTok) / 1_000_000 + searches * usdPerSearch

    /** Rough cost of one question and answer a few turns into a conversation, without searching. */
    val typicalExchangeUsd: Double get() = costUsd(TYPICAL_INPUT_TOKENS, TYPICAL_OUTPUT_TOKENS)

    /**
     * Rough cost of an answer that searched once: the results are read as input tokens, which
     * cost more than the search itself (measured on Claude, 2026-12: about 27K tokens).
     */
    val searchExchangeUsd: Double get() = costUsd(SEARCH_INPUT_TOKENS, TYPICAL_OUTPUT_TOKENS, searches = 1)

    companion object {
        private const val SEARCH_INPUT_TOKENS = 25_000L
        private const val TYPICAL_INPUT_TOKENS = 1_000L
        private const val TYPICAL_OUTPUT_TOKENS = 250L

        fun byId(id: String?): AiModel? = entries.firstOrNull { it.id == id }

        /** The text models offered for [provider]. */
        fun of(provider: Provider): List<AiModel> = entries.filter { it.provider == provider && !it.live }

        /** ChatGPT's speech-to-speech models, for voice mode. */
        val LIVE: List<AiModel> get() = entries.filter { it.live && it.provider == Provider.CHATGPT }

        /** Claude defaults to its strongest model; the others to their everyday one. */
        fun defaultFor(provider: Provider): AiModel = when (provider) {
            Provider.CLAUDE -> CLAUDE_OPUS
            Provider.CHATGPT -> GPT_SOL
            Provider.GEMINI -> GEMINI_HYDROGEN
            Provider.DOT -> DOT
        }
    }
}

private const val CLAUDE_SEARCH = 0.01
private const val OPENAI_SEARCH = 0.01
private const val GEMINI_SEARCH = 0.014
