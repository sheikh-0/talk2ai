package app.talk2ai.talk

import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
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

    suspend fun awaitIdle() { job?.join() }

    /** Starts a conversation turn with [listener], unless one is already running. */
    fun start(listener: Listener, requireFocus: Boolean = false) {
        if (job?.isCompleted == false) return
        job = scope.launch { converse(listener, requireFocus) }
    }

    /** Starts a live, speech-to-speech conversation, unless one is already running. */
    fun startLive(listener: Listener? = null, requireFocus: Boolean = false, live: LiveConversation) {
        if (job?.isCompleted == false) return
        job = scope.launch { converseLive(live, listener, requireFocus) }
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

    private suspend fun converse(listener: Listener, requireFocus: Boolean) {
        val focused = focus.acquire(onLost = ::stop)
        var message: String? = null
        try {
            message = if (requireFocus && !focused) NO_FOCUS else loop(listener)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Couldn’t complete the conversation"
        } finally {
            if (focused) focus.release()
            _state.value = TalkState(transcript = history.toList(), message = message)
        }
    }

    private suspend fun converseLive(live: LiveConversation, listener: Listener?, requireFocus: Boolean) {
        val focused = focus.acquire(onLost = ::stop)
        var message: String? = null
        try {
            if (requireFocus && !focused) {
                message = NO_FOCUS
                return
            }
            show(TalkState.Phase.CONNECTING)
            val events = LiveState()
            val problem = live.run(history.toList(), events)
            currentCoroutineContext().ensureActive()
            message = when {
                problem != null -> failed(problem)
                events.route != null -> navigate(events.route!!, listener)
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = failed("Voice mode stopped. Please try again.")
        } finally {
            if (focused) focus.release()
            _state.value = TalkState(transcript = history.toList(), message = message)
        }
    }

    /** Keeps the screen and the history up to date as a live conversation goes. */
    private inner class LiveState : LiveEvents {
        var route: AssistantAction.Navigate? = null
        private var pending: Turn? = null
        override fun listening() = show(TalkState.Phase.LISTENING, followUp = history.isNotEmpty())

        override fun thinking() {
            _state.update { it.copy(phase = TalkState.Phase.THINKING, transcript = listOfNotNull(pending)) }
        }

        override fun speaking() {
            _state.value = TalkState(TalkState.Phase.SPEAKING, listOfNotNull(pending))
        }

        override fun previewAnswer(text: String) {
            _state.update { it.copy(transcript = listOfNotNull(pending) + Turn.assistant(text)) }
        }

        override fun partial(text: String) = _state.update { it.copy(partial = text) }

        override fun heard(text: String) {
            if (text.isBlank()) return
            pending = Turn.user(text)
            _state.update { it.copy(transcript = history + Turn.user(text), partial = null) }
        }

        override fun said(text: String) {
            if (text.isBlank()) return
            pending?.let(history::add)
            pending = null
            history += Turn.assistant(text)
            _state.update { it.copy(transcript = history.toList()) }
        }

        override suspend fun act(action: AssistantAction): String? {
            currentCoroutineContext().ensureActive()
            if (action is AssistantAction.Navigate) {
                route = action
                return null
            }
            val error = actions.run(action)
            if (error == null && action is AssistantAction.Forget) history.clear()
            return error
        }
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
            val request = history + Turn.user(text)
            _state.value = TalkState(TalkState.Phase.THINKING, request)
            val reply = assistant.reply(request)
            currentCoroutineContext().ensureActive()
            when (reply) {
                is Reply.Failed -> return failed(reply.message)
                is Reply.Done -> {
                    // A new language first, so the confirmation is already spoken in it.
                    val (switches, others) = reply.actions.partition { it.isSetting }
                    if (switches.isNotEmpty() && others.isNotEmpty() &&
                        switches.any { it is AssistantAction.Remember || it is AssistantAction.Forget }) {
                        return failed("Please save the place and ask for directions separately.")
                    }
                    run(switches)?.let { return failed(it) }
                    if (others.size > 1) return failed("Please ask for one action at a time")
                    val route = others.singleOrNull() as? AssistantAction.Navigate
                    val exchange = listOf(Turn.user(text), Turn.assistant(reply.text))
                    val question = route?.let { actions.confirmation(it.destination) }
                    if (route != null && question != null) {
                        val problem = navigate(route, listener, question)
                        if (problem == null) history += exchange
                        return problem
                    }
                    if (switches.any { it is AssistantAction.Forget }) history.clear() else history += exchange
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

    /** Always release a live socket and its mic before local voice approval. */
    private suspend fun navigate(
        route: AssistantAction.Navigate,
        listener: Listener?,
        question: String? = actions.confirmation(route.destination),
    ): String? {
        if (question != null) {
            if (listener == null) return failed("I couldn't confirm the destination")
            _state.value = TalkState(TalkState.Phase.SPEAKING, listOf(Turn.assistant(question)))
            if (!voice.readBack(question)) return failed("Couldn’t read the address. Navigation cancelled.")
            _state.update { it.copy(phase = TalkState.Phase.LISTENING) }
            val response = listener.listen(true) { part -> _state.update { it.copy(partial = part) } }
            if (response is Heard.Failed) return failed(response.message)
            if (response !is Heard.Speech || !RouteCheck.accepted(response.text)) {
                return failed("Navigation cancelled")
            }
        }
        currentCoroutineContext().ensureActive()
        return actions.run(route)?.let { failed(it) }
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
        private const val NO_FOCUS = "Audio busy. Start drive mode on the phone when parked."
        const val MSG_NOTHING_HEARD = "Didn't hear anything"
    }
}
