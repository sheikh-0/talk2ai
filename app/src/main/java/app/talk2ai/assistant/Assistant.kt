package app.talk2ai.assistant

/** One spoken message of the conversation, as text. */
data class Turn(val role: Role, val text: String) {
    enum class Role { USER, ASSISTANT }

    companion object {
        fun user(text: String) = Turn(Role.USER, text)
        fun assistant(text: String) = Turn(Role.ASSISTANT, text)
    }
}

/** Tokens and web searches one reply used, priced at [model]'s list prices. */
data class TokenUsage(
    val inputTokens: Long,
    val outputTokens: Long,
    val model: AiModel,
    val searches: Int = 0,
    /** The exact cost when the model prices token kinds differently (voice mode: audio, text, cached). */
    val pricedUsd: Double? = null,
) {
    val costUsd: Double get() = pricedUsd ?: model.costUsd(inputTokens, outputTokens, searches)
}

sealed interface Reply {
    /**
     * [spoken]: the assistant already read [text] out as it arrived (Dot's messages), so don't say
     * it again. [actions]: what the app should do after saying [text].
     */
    data class Done(
        val text: String,
        val usage: TokenUsage? = null,
        val spoken: Boolean = false,
        val actions: List<AssistantAction> = emptyList(),
    ) : Reply {
        companion object {
            /** A reply from [text] and tool calls; when the model said nothing, the actions are named instead. */
            fun of(text: String, actions: List<AssistantAction>, usage: TokenUsage?): Reply? {
                val said = text.trim().ifEmpty { actions.joinToString(". ") { AssistantTools.spokenFallback(it) } }
                return if (said.isEmpty()) null else Done(said, usage, actions = actions)
            }
        }
    }

    /** [message] is short enough to show on the car screen and to be read out. */
    data class Failed(val message: String) : Reply
}

/** Answers the last user turn of a conversation. */
fun interface Assistant {
    suspend fun reply(history: List<Turn>): Reply
}

/** Adds each answered reply's tokens to [record]. */
class UsageRecordingAssistant(private val delegate: Assistant, private val record: (TokenUsage) -> Unit) : Assistant {
    override suspend fun reply(history: List<Turn>): Reply =
        delegate.reply(history).also { reply -> (reply as? Reply.Done)?.usage?.let(record) }
}

/** Fails without calling [delegate] while [blocked] gives a reason (the monthly limit). */
class LimitedAssistant(private val delegate: Assistant, private val blocked: () -> String?) : Assistant {
    override suspend fun reply(history: List<Turn>): Reply =
        blocked()?.let { Reply.Failed(it) } ?: delegate.reply(history)
}

/** Sends each conversation to the chosen provider's assistant, and makes its reply fit for speaking. */
class RoutingAssistant(private val provider: () -> Provider, private val assistants: Map<Provider, Assistant>) : Assistant {
    override suspend fun reply(history: List<Turn>): Reply {
        val assistant = assistants[provider()] ?: return Reply.Failed("${provider().label} isn't available")
        return when (val reply = assistant.reply(history)) {
            is Reply.Done -> (if (reply.spoken) reply.text else PlainText.clean(reply.text)).takeIf(String::isNotEmpty)
                ?.let { reply.copy(text = it) } ?: Reply.Failed("${provider().label} gave no answer")
            is Reply.Failed -> reply
        }
    }
}
