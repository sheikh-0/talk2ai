package app.talk2ai.assistant.slack

import app.talk2ai.assistant.Assistant
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import app.talk2ai.assistant.http.JsonApi
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Talks to the user's ChatGPT dot by direct message in Slack, as the user (their user token).
 *
 * Dot keeps its own memory, so only the newest question is sent. Dot often answers in several
 * messages ("One sec, checking…", then the answer), so each one is read out through [announce]
 * as soon as it arrives, and the reply ends once Dot has been quiet for [quietMs] ([holdingQuietMs]
 * after a short message, which is often a "checking…" before the answer). Messages Dot
 * sends after that are read out at the start of the next turn.
 */
class SlackDotAssistant(
    private val token: () -> String?,
    private val api: JsonApi,
    private val announce: suspend (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (String) -> Unit = {},
    private val pollMs: Long = POLL_MS,
    private val quietMs: Long = QUIET_MS,
    private val holdingQuietMs: Long = HOLDING_QUIET_MS,
    private val firstAnswerTimeoutMs: Long = FIRST_ANSWER_TIMEOUT_MS,
) : Assistant {
    /** Where Dot lives in this token's workspace; found once per token. */
    private data class Chat(val token: String, val me: String, val channel: String)

    private var chat: Chat? = null

    /** The newest message already handled, so nothing is read out twice. */
    private var seen: String? = null

    override suspend fun reply(history: List<Turn>): Reply {
        val key = token()?.trim()?.takeIf(String::isNotEmpty) ?: return Reply.Failed(Provider.DOT.noKeyMessage)
        val question = history.lastOrNull { it.role == Turn.Role.USER }?.text ?: return Reply.Failed(MSG_NO_ANSWER)
        val slack = SlackApi(api, key)
        return try {
            val chat = chat?.takeIf { it.token == key } ?: find(slack, key).also { chat = it; seen = null }
            converse(slack, chat, question)
        } catch (e: SlackError) {
            onError("Slack error ${e.code}${e.needed?.let { " (needs $it)" } ?: ""}")
            if (e.code in TOKEN_ERRORS) chat = null
            Reply.Failed(message(e))
        } catch (e: IOException) {
            onError("Slack unreachable: ${e.javaClass.simpleName}")
            Reply.Failed(MSG_OFFLINE)
        }
    }

    private suspend fun converse(slack: SlackApi, chat: Chat, question: String): Reply {
        val said = mutableListOf<String>()
        // Whatever Dot said after the last turn ended, before the new question.
        seen?.let { last -> readOut(newFromDot(slack, chat, last, thread = null), said) }
        val asked = slack.post(chat.channel, question)
        seen = asked
        val started = now()
        var lastHeard = started
        while (true) {
            delay(pollMs)
            if (readOut(newFromDot(slack, chat, seen ?: asked, thread = asked), said)) lastHeard = now()
            val quietFor = now() - lastHeard
            // A short message is often "One sec, checking…" with the answer still to come.
            val wait = if (said.lastOrNull().orEmpty().length < SHORT_CHARS) holdingQuietMs else quietMs
            when {
                said.isNotEmpty() && quietFor >= wait -> return Reply.Done(said.joinToString("\n"), spoken = true)
                said.isEmpty() && now() - started >= firstAnswerTimeoutMs -> return Reply.Failed(MSG_SLOW)
            }
        }
    }

    /** Dot's messages after [after], in the chat and in the thread under [thread]. */
    private suspend fun newFromDot(slack: SlackApi, chat: Chat, after: String, thread: String?): List<SlackMessage> {
        val inThread = thread?.let { slack.threadReplies(chat.channel, it) }.orEmpty()
        return (slack.messagesAfter(chat.channel, after) + inThread)
            .filter { it.user != chat.me && isAfter(it.ts, after) }
            .distinctBy { it.ts }
            .sortedBy { it.ts.toBigDecimalOrNull() }
    }

    /** Reads each message out; returns whether there was any. */
    private suspend fun readOut(messages: List<SlackMessage>, said: MutableList<String>): Boolean {
        messages.forEach { message ->
            seen = message.ts
            val text = SlackText.spoken(message.text)
            if (text.isNotEmpty()) {
                said += text
                announce(text)
            }
        }
        return messages.isNotEmpty()
    }

    /** Finds the direct-message chat with a bot whose name says "dot". */
    private suspend fun find(slack: SlackApi, key: String): Chat {
        val me = slack.myUserId()
        val channel = slack.directMessages().entries.firstOrNull { (_, user) ->
            user != me && slack.user(user).let { it.isBot && it.names.any { name -> DOT_NAME in name.lowercase() } }
        }?.key ?: throw SlackError(NO_DOT)
        return Chat(key, me, channel)
    }

    private fun message(e: SlackError): String = when (e.code) {
        in TOKEN_ERRORS -> "Slack rejected the token. Check it in the phone app"
        "missing_scope" -> "The Slack token is missing a permission${e.needed?.let { ": $it" } ?: ""}"
        NO_DOT -> "Couldn't find Dot in Slack. Open a direct message with your dot there first"
        "ratelimited" -> "Slack is busy. Try again in a minute"
        else -> "Slack didn't take the message"
    }

    companion object {
        const val MSG_OFFLINE = "Can't reach Slack. Check the phone's connection"
        const val MSG_SLOW = "Dot hasn't answered yet. I'll read its answer next time"
        const val MSG_NO_ANSWER = "Dot gave no answer"
        private const val NO_DOT = "no_dot"
        private const val DOT_NAME = "dot"
        private val TOKEN_ERRORS = setOf("invalid_auth", "not_authed", "token_revoked", "token_expired", "account_inactive")
        private const val POLL_MS = 2_000L
        private const val QUIET_MS = 8_000L
        private const val HOLDING_QUIET_MS = 30_000L
        private const val SHORT_CHARS = 60
        private const val FIRST_ANSWER_TIMEOUT_MS = 120_000L
    }
}
