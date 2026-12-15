package app.talk2ai.talk

import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The conversation loop shared by the car and the phone: listen, ask the assistant, speak the
 * answer, then (with follow-up on) listen again until the user goes quiet or stops it.
 *
 * [scope] must be single-threaded (the main thread in the app): the conversation history is
 * only touched from it. Pure Kotlin, so it is tested with fakes.
 */
class TalkEngine(
    private val scope: CoroutineScope,
    private val assistant: Assistant,
    private val voice: Voice,
    private val focus: Focus,
    private val followUp: () -> Boolean,
    /** Carries out what the assistant asked for (navigation, music, language). */
    private val actions: ActionRunner = ActionRunner { null },
) {
    private val _state = MutableStateFlow(TalkState())
    val state: StateFlow<TalkState> = _state.asStateFlow()

    private val history = mutableListOf<Turn>()
    private var job: Job? = null

    /** Starts a conversation turn with [listener], unless one is already running. */
    fun start(listener: Listener) {
        if (job?.isActive == true) return
        job = scope.launch { converse(listener) }
    }

    /** Starts a live, speech-to-speech conversation, unless one is already running. */
    fun startLive(live: LiveConversation) {
        if (job?.isActive == true) return
        job = scope.launch { converseLive(live) }
    }

    /** Ends the current turn wherever it is: listening, waiting for the answer or speaking. */
    fun stop() {
        job?.cancel()
    }

    /** Forgets the conversation so the next question starts fresh. */
    fun newConversation() {
        stop()
        history.clear()
        _state.value = TalkState()
    }

    private suspend fun converse(listener: Listener) {
        // Best effort: without focus (Android refuses it to apps not on screen) the conversation
        // still runs, only the music isn't paused.
        val focused = focus.acquire(onLost = ::stop)
        var message: String? = null
        try {
            message = loop(listener)
        } finally {
            if (focused) focus.release()
            _state.value = TalkState(transcript = history.toList(), message = message)
        }
    }

    private suspend fun converseLive(live: LiveConversation) {
        val focused = focus.acquire(onLost = ::stop)
        var message: String? = null
        try {
            show(TalkState.Phase.LISTENING)
            message = live.run(history.toList(), LiveState())
        } finally {
            if (focused) focus.release()
            _state.value = TalkState(transcript = history.toList(), message = message)
        }
    }

    /** Keeps the screen and the history up to date as a live conversation goes. */
    private inner class LiveState : LiveEvents {
        override fun listening() = show(TalkState.Phase.LISTENING, followUp = history.isNotEmpty())

        override fun thinking() = show(TalkState.Phase.THINKING)

        override fun speaking() = show(TalkState.Phase.SPEAKING)

        override fun partial(text: String) = _state.update { it.copy(partial = text) }

        override fun heard(text: String) {
            if (text.isBlank()) return
            history += Turn.user(text)
            _state.update { it.copy(transcript = history.toList(), partial = null) }
        }

        override fun said(text: String) {
            if (text.isBlank()) return
            history += Turn.assistant(text)
            _state.update { it.copy(transcript = history.toList()) }
        }

        override suspend fun act(action: AssistantAction): String? = actions.run(action)
    }

    /** Runs until the conversation ends; returns why, when it's worth showing. */
    private suspend fun loop(listener: Listener): String? {
        var followingUp = false
        while (true) {
            show(TalkState.Phase.LISTENING, followUp = followingUp)
            val text = when (val heard = listener.listen(followingUp) { partial -> _state.update { it.copy(partial = partial) } }) {
                is Heard.Speech -> heard.text
                Heard.Silence -> return if (followingUp) null else MSG_NOTHING_HEARD
                is Heard.Failed -> return failed(heard.message)
            }
            history += Turn.user(text)
            show(TalkState.Phase.THINKING)
            when (val reply = assistant.reply(history.toList())) {
                is Reply.Failed -> {
                    history.removeAt(history.lastIndex) // unanswered: don't send it again next time
                    return failed(reply.message)
                }
                is Reply.Done -> {
                    history += Turn.assistant(reply.text)
                    // A new language first, so the confirmation is already spoken in it.
                    val (switches, others) = reply.actions.partition { it.isSetting }
                    run(switches)?.let { return failed(it) }
                    show(TalkState.Phase.SPEAKING)
                    if (!reply.spoken) voice.say(reply.text)
                    if (others.isNotEmpty()) {
                        // Navigation or music takes over now: stop listening rather than talk over it.
                        return run(others)?.let { failed(it) }
                    }
                }
            }
            if (!followUp()) return null
            followingUp = true
        }
    }

    /** Runs [list] in order; returns the first failure's message. */
    private suspend fun run(list: List<AssistantAction>): String? {
        list.forEach { action -> actions.run(action)?.let { return it } }
        return null
    }

    /** Says what went wrong, since the driver may not be looking at the screen. */
    private suspend fun failed(message: String): String {
        _state.value = TalkState(TalkState.Phase.SPEAKING, history.toList(), message = message)
        voice.say(message)
        return message
    }

    private fun show(phase: TalkState.Phase, followUp: Boolean = false) {
        _state.value = TalkState(phase, history.toList(), followUp = followUp)
    }

    companion object {
        const val MSG_NOTHING_HEARD = "Didn't hear anything"
    }
}
