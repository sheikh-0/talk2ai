package app.talk2ai.talk

import app.talk2ai.assistant.AssistantAction

/** Does what the assistant asked for. */
fun interface ActionRunner {
    fun confirmation(destination: String): String? = null

    /** Returns null when done, else a short message saying why it couldn't be done, to be read out. */
    suspend fun run(action: AssistantAction): String?
}
