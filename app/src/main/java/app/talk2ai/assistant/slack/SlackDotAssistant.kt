package app.talk2ai.assistant.slack

import app.talk2ai.assistant.Assistant
import app.talk2ai.diagnostics.Event as Trace
import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import app.talk2ai.assistant.http.JsonApi
import kotlinx.coroutines.delay
import java.io.IOException
import java.math.BigDecimal

/**
 * Talks to the user's ChatGPT dot in its Slack direct-message chat.
 *
 * Dot ignores messages posted through Slack's API (Slack marks them as sent by an app), so the
 * question goes out through [sendAsUser]: the Reply button of the Slack app's latest notification
 * from Dot, which Slack sends as the user (tested 2026-12). Dot's answers are read with the user's
 * token, from the chat and from any thread with new replies, since a reply to a thread
 * notification lands in that thread.
 *
 * Dot keeps its own memory, so only the newest question is sent. Dot often answers in several
 * messages ("One sec, checking…", then the answer), so each one is read out through [announce]
 * as soon as it arrives, and the reply ends once Dot has been quiet for [quietMs] ([holdingQuietMs]
 * after a short message, which is often a "checking…" before the answer). Messages Dot sends
 * after that are read out at the start of the next turn.
 */
class SlackDotAssistant(
    private val token: () -> String?,
    private val api: JsonApi,
    /** Sends [text] as the user to the dot known by these names; false when there's no way to. */
    private val sendAsUser: suspend (dotNames: List<String>, text: String) -> Boolean,
    private val announce: suspend (String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val pollMs: Long = POLL_MS,
    private val quietMs: Long = QUIET_MS,
    private val holdingQuietMs: Long = HOLDING_QUIET_MS,
    private val firstAnswerTimeoutMs: Long = FIRST_ANSWER_TIMEOUT_MS,
) : Assistant {
    /** Where Dot lives in this token's workspace; found once per token. */
    private data class Chat(val token: String, val me: String, val channel: String, val dotNames: List<String>)

    private var chat: Chat? = null

    /** The newest message already handled, so nothing is read out twice. */
    private var seen: String? = null

    override suspend fun reply(history: List<Turn>): Reply {
        val key = token()?.trim()?.takeIf(String::isNotEmpty) ?: return Reply.Failed(Provider.DOT.noKeyMessage)
        if (!key.startsWith(USER_TOKEN_PREFIX)) return Reply.Failed(MSG_WRONG_TOKEN)
        val question = history.lastOrNull { it.role == Turn.Role.USER }?.text ?: return Reply.Failed(MSG_NO_ANSWER)
        val slack = SlackApi(api, key)
        return try {
            val chat = chat?.takeIf { it.token == key } ?: find(slack, key).also { chat = it; seen = null }
            converse(slack, chat, question)
        } catch (e: SlackError) {
            val issue = when (e.code) {
                in TOKEN_ERRORS -> Issue.AUTH
                "missing_scope" -> Issue.MISSING_SCOPE
                NO_DOT -> Issue.NO_DOT
                "ratelimited" -> Issue.RATE_LIMIT
                else -> Issue.UNKNOWN
            }
            Trace.SLACK_REPLY("failed" to true, "code" to issue)
            if (issue == Issue.AUTH) chat = null
            Reply.Failed(message(issue, e))
        } catch (e: IOException) {
            Trace.SLACK_REPLY("failed" to true, "error" to e)
            Reply.Failed(MSG_OFFLINE)
        }
    }

    private suspend fun converse(slack: SlackApi, chat: Chat, question: String): Reply {
        val said = mutableListOf<String>()
        val last = seen
        if (last == null) {
            seen = newest(slack.recent(chat.channel)) // start of a session: the past isn't news
        } else {
            readOut(newFromDot(slack, chat, last), said) // what Dot said after the last turn ended
        }
        if (!sendAsUser(chat.dotNames, question)) return Reply.Failed(MSG_NO_REPLY_ROUTE)
        val started = now()
        var lastHeard = started
        while (true) {
            delay(pollMs)
            if (readOut(newFromDot(slack, chat, seen ?: "0"), said)) lastHeard = now()
            // A short message is often "One sec, checking…" with the answer still to come.
            val wait = if (said.lastOrNull().orEmpty().length < SHORT_CHARS) holdingQuietMs else quietMs
            when {
                said.isNotEmpty() && now() - lastHeard >= wait -> return Reply.Done(said.joinToString("\n"), spoken = true)
                said.isEmpty() && now() - started >= firstAnswerTimeoutMs -> return Reply.Failed(MSG_SLOW)
            }
        }
    }

    /** Dot's messages after [after], in the chat and in every thread with newer replies. */
    private suspend fun newFromDot(slack: SlackApi, chat: Chat, after: String): List<SlackMessage> {
        val recent = slack.recent(chat.channel)
        val inThreads = recent.filter { m -> m.latestReply?.let { isAfter(it, after) } == true }
            .flatMap { slack.threadReplies(chat.channel, it.ts) }
        return (recent + inThreads)
            .filter { it.user != chat.me && isAfter(it.ts, after) }
            .distinctBy { it.ts }
            .sortedBy { it.ts.toBigDecimalOrNull() ?: BigDecimal.ZERO }
    }

    /** The newest ts in [messages], thread replies included. */
    private fun newest(messages: List<SlackMessage>): String =
        messages.flatMap { listOfNotNull(it.ts, it.latestReply) }
            .maxByOrNull { it.toBigDecimalOrNull() ?: BigDecimal.ZERO } ?: "0"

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

    /**
     * Finds the direct-message chat with the dot: a bot named like "…dot", else the ChatGPT app
     * (in Slack the dot may answer as the ChatGPT app).
     */
    private suspend fun find(slack: SlackApi, key: String): Chat {
        val me = slack.myUserId()
        val bots = slack.directMessages().filterValues { it != me }
            .mapNotNull { (channel, id) -> slack.user(id).takeIf { it.isBot }?.let { channel to it.names } }
        val (channel, names) = DOT_NAMES.firstNotNullOfOrNull { wanted ->
            bots.firstOrNull { (_, names) -> names.any { wanted in it.lowercase() } }
        } ?: throw SlackError(NO_DOT)
        return Chat(key, me, channel, names)
    }

    private enum class Issue { AUTH, MISSING_SCOPE, NO_DOT, RATE_LIMIT, UNKNOWN }

    private fun message(issue: Issue, e: SlackError): String = when (issue) {
        Issue.AUTH -> "Slack rejected the token. Check it in the phone app"
        Issue.MISSING_SCOPE -> "The Slack token is missing a permission${e.needed?.let { ": $it" } ?: ""}"
        Issue.NO_DOT -> "Couldn't find Dot in Slack. Open a direct message with your dot there first"
        Issue.RATE_LIMIT -> "Slack is busy. Try again in a minute"
        Issue.UNKNOWN -> "Slack didn't answer properly"
    }

    companion object {
        const val MSG_OFFLINE = "Can't reach Slack. Check the phone's connection"
        const val MSG_SLOW = "Dot hasn't answered yet. I'll read its answer next time"
        const val MSG_NO_ANSWER = "Dot gave no answer"
        const val MSG_NO_REPLY_ROUTE = "There's no Slack notification from Dot on the phone to reply to"

        /** App-level (xapp-), bot (xoxb-) and configuration (xoxe-) tokens can't read the user's messages. */
        const val MSG_WRONG_TOKEN = "That's not a Slack user token. Use the User OAuth Token, starting with xoxp"
        private const val USER_TOKEN_PREFIX = "xoxp-"
        private const val NO_DOT = "no_dot"

        /** In order of preference. */
        private val DOT_NAMES = listOf("dot", "chatgpt")
        private val TOKEN_ERRORS = setOf("invalid_auth", "not_authed", "token_revoked", "token_expired", "account_inactive")
        private const val POLL_MS = 2_000L
        private const val QUIET_MS = 8_000L
        private const val HOLDING_QUIET_MS = 30_000L
        private const val SHORT_CHARS = 60
        private const val FIRST_ANSWER_TIMEOUT_MS = 120_000L
    }
}
