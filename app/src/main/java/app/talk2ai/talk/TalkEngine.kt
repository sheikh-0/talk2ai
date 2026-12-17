package app.talk2ai.talk

import app.talk2ai.diagnostics.Event as Trace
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import app.talk2ai.voice.ConfirmationWindow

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
    private var handoff: String? = null

    /** Keep only fixed handoff instructions visible briefly, never readbacks or message bodies. */
    private suspend fun explainHandoff(text: String) {
        handoff = text
        _state.value = TalkState(TalkState.Phase.SPEAKING, local = text)
        voice.say(text)
    }

    private suspend fun finishTurn(message: String?) {
        val note = handoff.takeIf { currentCoroutineContext().isActive && (message == null || message == it) }
        handoff = null
        val idle = TalkState(transcript = history.toList(), message = message, local = note)
        _state.value = idle
        if (note != null) scope.launch {
            delay(15_000L)
            if (_state.value === idle) _state.value = idle.copy(local = null)
        }
    }

    suspend fun awaitIdle() { job?.join() }

    /** Read a notification only when the microphone and speaker are idle. */
    fun announce(text: String) {
        if (job?.isCompleted == false || state.value.active) return
        launchSession(false, true) {
            val focused = acquireFocus()
            try {
                if (focused) {
                    _state.value = TalkState(TalkState.Phase.SPEAKING, local = text)
                    voice.say(text)
                    Trace.MESSAGE_READ("automatic" to true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Trace.SESSION_ERROR("error" to e)
            } finally {
                if (focused) focus.release()
                _state.value = TalkState(transcript = history.toList())
            }
        }
    }

    /** Starts a conversation turn with [listener], unless one is already running. */
    fun start(listener: Listener, requireFocus: Boolean = false) {
        if (job?.isCompleted == false) return
        launchSession(false, requireFocus) { converse(listener, requireFocus) }
    }

    /** Starts a live, speech-to-speech conversation, unless one is already running. */
    fun startLive(listener: Listener? = null, requireFocus: Boolean = false, live: LiveConversation) {
        if (job?.isCompleted == false) return
        actions.beginTurn()
        launchSession(true, requireFocus) { converseLive(live, listener, requireFocus) }
    }

    private fun launchSession(live: Boolean, requireFocus: Boolean, block: suspend () -> Unit) {
        Trace.SESSION_START("live" to live, "focusRequired" to requireFocus, "history" to history.size)
        job = scope.launch { block() }.also { running ->
            running.invokeOnCompletion { cause ->
                Trace.SESSION_END("cancelled" to (cause is CancellationException),
                    "failed" to (cause != null && cause !is CancellationException || state.value.message != null))
            }
        }
    }

    /** Ends the current turn wherever it is: listening, waiting for the answer or speaking. */
    fun stop() {
        if (job?.isActive == true) Trace.SESSION_STOP()
        job?.cancel()
    }

    /** Forgets the conversation so the next question starts fresh. */
    fun newConversation() {
        stop()
        Trace.NEW_CHAT()
        history.clear()
        _state.value = TalkState()
    }

    /** A delayed callback from the previous recorder must never stop its successor. */
    private suspend fun acquireFocus(): Boolean {
        val owner = currentCoroutineContext()[Job]!!
        return focus.acquire { owner.cancel() }
    }

    private suspend fun converse(listener: Listener, requireFocus: Boolean) {
        val focused = acquireFocus()
        var message: String? = null
        try {
            message = if (requireFocus && !focused) NO_FOCUS else loop(listener)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Trace.SESSION_ERROR("error" to e)
            message = "Couldn’t complete the conversation"
        } finally {
            if (focused) focus.release()
            finishTurn(message)
        }
    }

    private suspend fun converseLive(live: LiveConversation, listener: Listener?, requireFocus: Boolean) {
        val focused = acquireFocus()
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
                events.contact != null -> communicate(events.contact!!, listener)
                events.route != null -> navigate(events.route!!, listener)
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Trace.SESSION_ERROR("error" to e)
            message = failed("Voice mode stopped. Please try again.")
        } finally {
            if (focused) focus.release()
            finishTurn(message)
        }
    }

    /** Keeps the screen and the history up to date as a live conversation goes. */
    private inner class LiveState : LiveEvents {
        var route: AssistantAction.Navigate? = null
        var contact: AssistantAction.Contact? = null
        private var pending: Turn? = null
        private var answeredHere = false
        override fun listening() = show(TalkState.Phase.LISTENING, followUp = answeredHere)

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
            answeredHere = true
            pending?.let(history::add)
            pending = null
            history += Turn.assistant(text)
            _state.update { it.copy(transcript = history.toList()) }
        }

        override suspend fun act(action: AssistantAction): String? {
            currentCoroutineContext().ensureActive()
            Trace.TOOL("live" to true, "kind" to action.kind)
            if (route != null || contact != null) return "Please ask for one action at a time."
            if (action is AssistantAction.Contact) {
                contact = action
                return null
            }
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
            actions.beginTurn()
            show(TalkState.Phase.LISTENING, followUp = followingUp)
            val text = when (val heard = listener.listen(followingUp) { partial -> _state.update { it.copy(partial = partial) } }) {
                is Heard.Speech -> heard.text
                Heard.Silence -> return if (followingUp) null else MSG_NOTHING_HEARD
                is Heard.Failed -> return failed(heard.message)
            }
            localContact(text)?.let { (contact, plan) -> return communicate(contact, listener, plan) }
            when (val reply = ask(text)) {
                is Reply.Failed -> return failed(reply.message)
                is Reply.Done -> {
                    // A new language first, so the confirmation is already spoken in it.
                    reply.actions.forEach { Trace.TOOL("live" to false, "kind" to it.kind) }
                    if (reply.actions.any { it is AssistantAction.Contact }) {
                        val contact = reply.actions.singleOrNull() as? AssistantAction.Contact
                            ?: return failed("Please ask for one action at a time.")
                        return communicate(contact, listener)
                    }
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
                    if (route != null && (question != null || route.waze)) {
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

    private suspend fun ask(text: String): Reply {
        val request = history + Turn.user(text)
        _state.value = TalkState(TalkState.Phase.THINKING, request)
        val reply = assistant.reply(request)
        currentCoroutineContext().ensureActive()
        return reply
    }

    /** Keep explicit drafts, WhatsApp calls and readouts local even when there is no target. */
    private suspend fun localContact(text: String): Pair<AssistantAction.Contact, ContactPlan>? {
        val request = ContactCommands.parse(text) ?: return null
        val plan = prepareContact(request)
        if (plan is ContactPlan.Unmatched && (request.operation == AssistantAction.Operation.PHONE ||
                request.operation == AssistantAction.Operation.REPLY)) return null
        return request to plan
    }

    private suspend fun prepareContact(request: AssistantAction.Contact): ContactPlan {
        show(TalkState.Phase.THINKING)
        val plan = actions.prepare(request)
        currentCoroutineContext().ensureActive()
        return plan
    }

    private suspend fun communicate(
        request: AssistantAction.Contact, listener: Listener?, prepared: ContactPlan? = null,
    ): String? {
        val plan = prepared ?: prepareContact(request)
        val message = when (plan) {
            is ContactPlan.Unmatched -> plan.text
            is ContactPlan.Notice -> plan.text
            is ContactPlan.Confirm -> {
                if (listener == null) return failed("Cannot confirm. Cancelled.")
                _state.value = TalkState(TalkState.Phase.SPEAKING, local = plan.question, privateReadback = true)
                if (!voice.readBack(plan.question)) return failed("Couldn’t read this aloud. Cancelled.")
                val response = confirmation(listener)
                if (response is Heard.Failed) return failed(response.message)
                if (response !is Heard.Speech || !RouteCheck.accepted(response.text)) return failed("Cancelled.")
                currentCoroutineContext().ensureActive()
                show(TalkState.Phase.THINKING)
                plan.perform()
            }
        }
        if (message != null) {
            if (plan is ContactPlan.Confirm && (request.operation == AssistantAction.Operation.WHATSAPP ||
                    request.operation == AssistantAction.Operation.SMS)) {
                explainHandoff(message)
            } else {
                _state.value = TalkState(TalkState.Phase.SPEAKING, local = message)
                voice.say(message)
            }
        }
        return null
    }

    private var nextConfirmation = 0L
    private var tap: CompletableDeferred<Heard>? = null

    fun answerConfirmation(id: Long, yes: Boolean) {
        if (_state.value.confirmationId != id || job?.isActive != true) return
        tap?.complete(Heard.Speech(if (yes) "yes" else "no"))
    }

    /** One deadline includes mic setup, reconnects and decoder drain. No follow-up or AI turn. */
    private suspend fun confirmation(listener: Listener): Heard {
        val id = ++nextConfirmation
        val button = CompletableDeferred<Heard>()
        tap = button
        _state.update { it.copy(confirmationId = id) }
        val response = try {
            withTimeoutOrNull(ConfirmationWindow.DEADLINE_MS) {
                val speech = async {
                    listener.confirm(
                        onOpen = {
                            Trace.CONFIRM_LISTEN()
                            _state.update { it.copy(phase = TalkState.Phase.LISTENING) }
                        },
                        onPartial = { part -> _state.update { it.copy(partial = part) } },
                    )
                }
                try {
                    select {
                        button.onAwait { it }
                        speech.onAwait { it }
                    }
                } finally {
                    speech.cancel()
                }
            }
        } finally {
            tap = null
            _state.update { it.copy(confirmationId = null) }
        }
        Trace.CONFIRM_RESULT("tap" to button.isCompleted, "accepted" to (response is Heard.Speech && RouteCheck.accepted(response.text)),
            "silence" to (response == Heard.Silence), "timeout" to (response == null), "failed" to (response is Heard.Failed))
        return response ?: Heard.Silence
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
            val read = voice.readBack(question)
            Trace.READBACK("success" to read)
            if (!read) return failed("Couldn’t read the address. Navigation cancelled.")
            val response = confirmation(listener)
            val accepted = response is Heard.Speech && RouteCheck.accepted(response.text)
            if (response is Heard.Failed) return failed(response.message)
            if (!accepted) {
                return failed("Navigation cancelled")
            }
        }
        currentCoroutineContext().ensureActive()
        return actions.navigate(route, ::explainHandoff)?.also { explainHandoff(it) }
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
