package app.talk2ai.talk

import app.talk2ai.assistant.Turn

/** What the car screen and the phone show. */
data class TalkState(
    val phase: Phase = Phase.IDLE,
    /** The conversation so far, oldest first. */
    val transcript: List<Turn> = emptyList(),
    /** What the recognizer has made of the current utterance so far. */
    val partial: String? = null,
    /** Listening again right after an answer, rather than after a tap. */
    val followUp: Boolean = false,
    /** Why the last conversation stopped, when it wasn't simply finished. */
    val message: String? = null,
) {
    enum class Phase { IDLE, CONNECTING, LISTENING, THINKING, SPEAKING }

    val active: Boolean get() = phase != Phase.IDLE
}
