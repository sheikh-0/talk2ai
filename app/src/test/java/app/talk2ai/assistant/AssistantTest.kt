package app.talk2ai.assistant

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AssistantPromptTest {

    private fun turns(n: Int) = (1..n).map { if (it % 2 == 1) Turn.user("q$it") else Turn.assistant("a$it") }

    @Test
    fun `a short conversation is sent whole`() {
        assertEquals(turns(5), AssistantPrompt.window(turns(5)))
    }

    @Test
    fun `a long conversation keeps the latest turns and starts with the user`() {
        val window = AssistantPrompt.window(turns(41), maxTurns = 10)
        assertEquals(Turn.Role.USER, window.first().role)
        assertEquals("q41", window.last().text)
        assertTrue(window.size <= 10)
    }

    @Test
    fun `no user turn means nothing to send`() {
        assertTrue(AssistantPrompt.window(listOf(Turn.assistant("hello"))).isEmpty())
    }

    @Test
    fun `the system prompt names the language and the date`() {
        val prompt = AssistantPrompt.system(LocalDate.of(2026, 12, 13), "Hebrew", webSearch = false)
        assertTrue("Hebrew" in prompt)
        assertTrue("Sunday, 13 December 2026" in prompt)
        assertTrue("no live data" in prompt)
    }

    @Test
    fun `with web search the prompt says when to search instead of denying live data`() {
        val prompt = AssistantPrompt.system(LocalDate.of(2026, 12, 13), "English", webSearch = true)
        assertTrue("search the web" in prompt)
        assertFalse("no live data" in prompt)
    }
}

class AssistantWrappersTest {

    private val usage = TokenUsage(1_000, 200, AiModel.CLAUDE_HAIKU)

    @Test
    fun `answered replies are recorded, failures are not`() = runTest {
        val recorded = mutableListOf<TokenUsage>()
        UsageRecordingAssistant({ Reply.Done("hi", usage) }, recorded::add).reply(listOf(Turn.user("q")))
        UsageRecordingAssistant({ Reply.Failed("no") }, recorded::add).reply(listOf(Turn.user("q")))
        assertEquals(listOf(usage), recorded)
    }

    @Test
    fun `the limit stops requests before they are sent`() = runTest {
        var asked = 0
        val limited = LimitedAssistant({ asked++; Reply.Done("hi") }) { "limit reached" }
        assertEquals(Reply.Failed("limit reached"), limited.reply(listOf(Turn.user("q"))))
        assertEquals(0, asked)
        assertEquals(Reply.Done("hi"), LimitedAssistant({ Reply.Done("hi") }) { null }.reply(listOf(Turn.user("q"))))
    }

    @Test
    fun `cost is priced per model, searches included`() {
        assertEquals(0.0002, usage.costUsd, 1e-12)
        assertEquals(0.008, TokenUsage(1_000, 200, AiModel.CLAUDE_OPUS).costUsd, 1e-12)
        assertEquals(0.0202, TokenUsage(1_000, 200, AiModel.CLAUDE_HAIKU, searches = 2).costUsd, 1e-12)
        assertEquals(0.028, TokenUsage(0, 0, AiModel.GEMINI_HYDROGEN, searches = 2).costUsd, 1e-12)
    }

    @Test
    fun `the router asks the chosen provider and cleans its reply for speaking`() = runTest {
        var provider = Provider.CLAUDE
        val router = RoutingAssistant(
            { provider },
            mapOf(
                Provider.CLAUDE to Assistant { Reply.Done("From Claude") },
                Provider.CHATGPT to Assistant { Reply.Done("**Sunny** today ([weather.com](https://weather.com/x)).") },
                Provider.DOT to Assistant { Reply.Done("Already said *as is*", spoken = true) },
            ),
        )
        assertEquals(Reply.Done("From Claude"), router.reply(listOf(Turn.user("q"))))
        provider = Provider.CHATGPT
        assertEquals(Reply.Done("Sunny today."), router.reply(listOf(Turn.user("q"))))
        provider = Provider.DOT
        assertEquals(Reply.Done("Already said *as is*", spoken = true), router.reply(listOf(Turn.user("q"))))
        provider = Provider.GEMINI
        assertTrue(router.reply(listOf(Turn.user("q"))) is Reply.Failed)
    }
}

class ApiUsageTest {

    private val opus = TokenUsage(1_000_000, 0, AiModel.CLAUDE_OPUS) // $4

    @Test
    fun `answers add to the totals and to this month`() {
        val usage = ApiUsage().plus(opus, "2026-12").plus(opus, "2026-12")
        assertEquals(2, usage.answers)
        assertEquals(8.0, usage.costUsd, 1e-9)
        assertEquals(8.0, usage.spentUsdIn("2026-12"), 1e-9)
    }

    @Test
    fun `a new month starts from zero`() {
        val usage = ApiUsage().plus(opus, "2026-12").plus(opus, "2027-01")
        assertEquals(4.0, usage.spentUsdIn("2027-01"), 1e-9)
        assertEquals(0.0, usage.spentUsdIn("2027-02"), 1e-9)
        assertEquals(8.0, usage.costUsd, 1e-9)
    }

    @Test
    fun `the limit applies once it is reached`() {
        val usage = ApiUsage().plus(opus, "2026-12")
        assertEquals(null, usage.limitMessage(null, "2026-12"))
        assertEquals(null, usage.limitMessage(5, "2026-12"))
        assertTrue(usage.limitMessage(4, "2026-12")!!.contains("4 dollars"))
        assertEquals(null, usage.limitMessage(4, "2027-01"))
    }

    @Test
    fun `searches are counted`() {
        val usage = ApiUsage().plus(TokenUsage(10, 10, AiModel.GPT_LUNA, searches = 2), "2026-12")
        assertEquals(2, usage.searches)
        assertEquals(0, usage.resetTotals().searches)
    }

    @Test
    fun `a reset keeps this month's spend, so it doesn't lift the limit`() {
        val usage = ApiUsage().plus(opus, "2026-12").resetTotals()
        assertEquals(0, usage.answers)
        assertEquals(0.0, usage.costUsd, 1e-9)
        assertTrue(usage.limitMessage(4, "2026-12") != null)
    }
}
