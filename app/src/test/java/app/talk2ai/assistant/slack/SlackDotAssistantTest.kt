@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.talk2ai.assistant.slack

import app.talk2ai.assistant.Provider
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.Turn
import app.talk2ai.assistant.http.JsonApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Locale

/**
 * A tiny Slack: one workspace with a person and a dot in the user's direct messages. Questions
 * arrive through [send] (the notification reply); Dot's answers are scripted to appear after a
 * number of history polls, in the chat or in a thread.
 */
private class FakeSlack(private val dotIsBot: Boolean = true, private val dotName: String = "paul-dot") : Interceptor {
    data class Scripted(val afterPolls: Int, val text: String, val inThread: Boolean = false)

    private data class Msg(val ts: String, val user: String, val text: String, val thread: String? = null)

    val script = ArrayDeque<Scripted>()
    val posted = mutableListOf<String>()
    val paths = mutableListOf<String>()
    var authError: String? = null
    var offline = false
    private val messages = mutableListOf<Msg>()
    private var clock = 0
    private var polls = 0

    private fun nextTs() = String.format(Locale.US, "1765650000.%06d", ++clock)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (offline) throw IOException("offline")
        val method = request.url.pathSegments.last()
        paths += method
        val q = request.url
        val body = when (method) {
            "auth.test" -> authError?.let { """{"ok":false,"error":"$it"}""" } ?: """{"ok":true,"user_id":"UME"}"""
            "conversations.list" -> """{"ok":true,"channels":[{"id":"D_BOB","user":"UBOB"},{"id":"D_DOT","user":"UDOT"}]}"""
            "users.info" -> when (q.queryParameter("user")) {
                "UBOB" -> """{"ok":true,"user":{"id":"UBOB","name":"bob","is_bot":false,"profile":{"display_name":"Bob"}}}"""
                else -> """{"ok":true,"user":{"id":"UDOT","name":"$dotName","is_bot":$dotIsBot,"profile":{"real_name":"Dot"}}}"""
            }
            "conversations.history" -> {
                if (posted.isNotEmpty()) polls++ // Dot answers only once asked
                while (script.firstOrNull()?.let { polls >= it.afterPolls } == true) {
                    val s = script.removeFirst()
                    val parent = messages.lastOrNull { it.user == "UME" && it.thread == null }?.ts
                    messages += Msg(nextTs(), "UDOT", s.text, thread = if (s.inThread) parent else null)
                }
                list(messages.filter { it.thread == null }.takeLast(20))
            }
            "conversations.replies" -> {
                val parent = q.queryParameter("ts")!!
                list(messages.filter { it.ts == parent } + messages.filter { it.thread == parent })
            }
            else -> """{"ok":false,"error":"unknown_method"}"""
        }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    private fun list(items: List<Msg>) = """{"ok":true,"messages":[${items.reversed().joinToString(",") { m ->
        val latest = messages.lastOrNull { it.thread == m.ts }?.let { ""","latest_reply":"${it.ts}"""" } ?: ""
        """{"ts":"${m.ts}","user":"${m.user}","text":${JsonPrimitive(m.text)}$latest}"""
    }}]}"""

    /** The Slack app's notification reply: sent as the user. */
    fun send(names: List<String>, text: String): Boolean {
        sentTo += names
        posted += text
        messages += Msg(nextTs(), "UME", text)
        return true
    }

    /** A message already in the chat before the session started. */
    fun earlier(user: String, text: String) {
        messages += Msg(nextTs(), user, text)
    }

    val sentTo = mutableListOf<String>()

    fun api() = JsonApi(OkHttpClient.Builder().addInterceptor(this).build())
}

class SlackDotAssistantTest {
    private val said = mutableListOf<String>()

    private fun TestScope.dot(
        slack: FakeSlack,
        token: String? = "xoxp-test",
        canReply: Boolean = true,
        onSay: () -> Unit = {},
    ) = SlackDotAssistant(
        token = { token },
        api = slack.api(),
        sendAsUser = { names, text -> canReply && slack.send(names, text) },
        announce = {
            said += it
            onSay()
        },
        now = { testScheduler.currentTime },
        pollMs = 1_000,
        quietMs = 5_000,
        holdingQuietMs = 20_000,
        firstAnswerTimeoutMs = 60_000,
    )

    private val question = listOf(Turn.user("Weather in Haifa?"), Turn.assistant("Sunny."), Turn.user("And tomorrow?"))

    @Test
    fun `posts only the newest question to the dot and reads its answer out as it arrives`() = runTest {
        val slack = FakeSlack().apply { script += FakeSlack.Scripted(2, "*Rain* tomorrow, see <https://weather.example/x|the forecast> :umbrella:") }
        val reply = dot(slack).reply(question)

        assertEquals(listOf("And tomorrow?"), slack.posted)
        assertEquals(listOf("paul-dot", "Dot"), slack.sentTo)
        assertEquals(listOf("Rain tomorrow, see the forecast"), said)
        assertEquals(Reply.Done("Rain tomorrow, see the forecast", spoken = true), reply)
    }

    @Test
    fun `a holding message is followed by the answer, both read out`() = runTest {
        val slack = FakeSlack().apply {
            script += FakeSlack.Scripted(1, "One sec, checking.")
            script += FakeSlack.Scripted(12, "Cascais on Monday: dry with hazy sunshine, 6 to 16 degrees. Bring a jacket.")
        }
        val reply = dot(slack).reply(question)

        assertEquals(2, said.size)
        assertEquals(said.joinToString("\n"), (reply as Reply.Done).text)
        assertTrue(reply.spoken)
    }

    @Test
    fun `answers in a thread under the question are read too`() = runTest {
        val slack = FakeSlack().apply { script += FakeSlack.Scripted(1, "In a thread, with a longer answer than a holding message.", inThread = true) }
        val reply = dot(slack).reply(question)

        assertEquals(listOf("In a thread, with a longer answer than a holding message."), said)
        assertTrue(reply is Reply.Done)
    }

    @Test
    fun `no answer in time fails, and the late answer is read at the start of the next turn`() = runTest {
        val slack = FakeSlack().apply { script += FakeSlack.Scripted(61, "Sorry, that took a while: it will rain all day tomorrow.") }
        val postedWhenSaid = mutableListOf<Int>()
        val dot = dot(slack) { postedWhenSaid += slack.posted.size }

        assertEquals(Reply.Failed(SlackDotAssistant.MSG_SLOW), dot.reply(question))
        assertTrue(said.isEmpty())

        slack.script += FakeSlack.Scripted(63, "You're welcome, anything else you need for the drive?")
        val next = dot.reply(listOf(Turn.user("Thanks")))
        assertEquals(
            listOf("Sorry, that took a while: it will rain all day tomorrow.", "You're welcome, anything else you need for the drive?"),
            said,
        )
        assertEquals(listOf(1, 2), postedWhenSaid) // the late answer came before "Thanks" was sent
        assertEquals(Reply.Done(said.joinToString("\n"), spoken = true), next)
    }

    @Test
    fun `the dot is found once and its chat reused`() = runTest {
        val slack = FakeSlack().apply {
            script += FakeSlack.Scripted(1, "First answer, long enough not to be a holding message.")
            script += FakeSlack.Scripted(8, "Second answer, long enough not to be a holding message.")
        }
        val dot = dot(slack)
        dot.reply(question)
        dot.reply(listOf(Turn.user("Next")))

        assertEquals(1, slack.paths.count { it == "auth.test" })
        assertEquals(1, slack.paths.count { it == "conversations.list" })
    }

    @Test
    fun `without a bot named dot it talks to the ChatGPT app`() = runTest {
        val slack = FakeSlack(dotName = "chatgpt").apply { script += FakeSlack.Scripted(1, "Hi, this is your dot answering from the ChatGPT app.") }
        assertTrue(dot(slack).reply(question) is Reply.Done)
        assertEquals(listOf("And tomorrow?"), slack.posted)
    }

    @Test
    fun `what Dot said before the session started isn't read out`() = runTest {
        val slack = FakeSlack().apply {
            earlier("UDOT", "Old news from yesterday, long enough not to be a holding message.")
            script += FakeSlack.Scripted(1, "Fresh answer, long enough not to be a holding message.")
        }
        dot(slack).reply(question)
        assertEquals(listOf("Fresh answer, long enough not to be a holding message."), said)
    }

    @Test
    fun `without a Slack notification to reply to it says so`() = runTest {
        val slack = FakeSlack()
        assertEquals(Reply.Failed(SlackDotAssistant.MSG_NO_REPLY_ROUTE), dot(slack, canReply = false).reply(question))
        assertTrue(slack.posted.isEmpty())
    }

    @Test
    fun `an app or bot token is refused before calling Slack`() = runTest {
        val slack = FakeSlack()
        assertEquals(Reply.Failed(SlackDotAssistant.MSG_WRONG_TOKEN), dot(slack, token = "xapp-1-A0-123-abc").reply(question))
        assertEquals(Reply.Failed(SlackDotAssistant.MSG_WRONG_TOKEN), dot(slack, token = "xoxb-123").reply(question))
        assertTrue(slack.paths.isEmpty())
    }

    @Test
    fun `without a token it asks for one`() = runTest {
        assertEquals(Reply.Failed(Provider.DOT.noKeyMessage), dot(FakeSlack(), token = null).reply(question))
        assertEquals("Add a Slack user token in the phone app", Provider.DOT.noKeyMessage)
    }

    @Test
    fun `a rejected token, a missing dot and no network each get a clear message`() = runTest {
        val rejected = dot(FakeSlack().apply { authError = "invalid_auth" }).reply(question)
        assertEquals(Reply.Failed("Slack rejected the token. Check it in the phone app"), rejected)

        val noDot = dot(FakeSlack(dotIsBot = false)).reply(question)
        assertEquals(Reply.Failed("Couldn't find Dot in Slack. Open a direct message with your dot there first"), noDot)

        val offline = dot(FakeSlack().apply { offline = true }).reply(question)
        assertEquals(Reply.Failed(SlackDotAssistant.MSG_OFFLINE), offline)
    }
}

class SlackTextTest {
    @Test
    fun `slack markup becomes plain spoken text`() {
        assertEquals(
            "Hi Dot, Rain & wind, see the forecast or general now",
            SlackText.spoken("Hi <@U123> Dot, *Rain* &amp; _wind_, see <https://x.example/a|the forecast> or <#C1|general> <https://bare.example> now :wave:"),
        )
    }
}
