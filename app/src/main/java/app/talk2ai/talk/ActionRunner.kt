package app.talk2ai.talk

import app.talk2ai.assistant.AssistantAction

/** Does what the assistant asked for. */
fun interface ActionRunner {
    fun beginTurn() {}

    suspend fun prepare(request: AssistantAction.Contact): ContactPlan =
        ContactPlan.Notice("Contact actions are unavailable.")

    /** Announce host limitations before the map app can take audio focus. */
    suspend fun navigate(route: AssistantAction.Navigate, announce: suspend (String) -> Unit): String? = run(route)

    fun confirmation(destination: String): String? = null

    /** Returns null when done, else a short message saying why it couldn't be done, to be read out. */
    suspend fun run(action: AssistantAction): String?
}
