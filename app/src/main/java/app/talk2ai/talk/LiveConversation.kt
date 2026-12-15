package app.talk2ai.talk

import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.Turn

/**
 * A spoken conversation that runs by itself (speech to speech: the model hears the user and
 * answers in its own voice), as opposed to the engine's listen, ask and read-aloud turns.
 */
fun interface LiveConversation {
    /**
     * Talks until the conversation ends, reporting what happens to [events]; [history] is the
     * conversation so far. Returns why it ended, when it's worth saying, else null.
     */
    suspend fun run(history: List<Turn>, events: LiveEvents): String?
}

/** What a [LiveConversation] tells the engine, which keeps the screen and the history. */
interface LiveEvents {
    fun listening()

    fun thinking()

    fun speaking()

    /** Display an in-progress answer without committing a potentially cancelled response. */
    fun previewAnswer(text: String) {}

    /** What the user is saying, as recognized so far. */
    fun partial(text: String)

    /** What the user said. */
    fun heard(text: String)

    /** What the assistant said. */
    fun said(text: String)

    /** Carries out [action]; returns why it couldn't be done, else null. */
    suspend fun act(action: AssistantAction): String?
}
