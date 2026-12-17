package app.talk2ai.assistant.http

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.settings.SpeechLanguage
import app.talk2ai.assistant.Reply
import app.talk2ai.assistant.TokenUsage
import app.talk2ai.assistant.Turn
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

/** Canned HTTP: each request gets the next (status, body), and is kept for inspection. */
private class Canned(vararg responses: Pair<Int, String>) : Interceptor {
    private val queue = ArrayDeque(responses.toList())
    val requests = mutableListOf<Request>()
    val bodies = mutableListOf<JsonObject>()
    var failWith: IOException? = null

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        requests += request
        bodies += Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
        failWith?.let { throw it }
        val (status, body) = queue.removeFirst()
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("canned")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    fun api() = JsonApi(OkHttpClient.Builder().addInterceptor(this).build())
}

private val CONVERSATION = listOf(Turn.user("Weather in Haifa?"), Turn.assistant("Sunny, 24."), Turn.user("And tomorrow?"))

private fun assistant(protocol: app.talk2ai.assistant.http.Protocol, canned: Canned, model: AiModel, search: Boolean = true, key: String? = "test-key") =
    HttpAssistant(protocol, { key }, { model }, { "English" }, { search }, today = { LocalDate.of(2026, 12, 13) }, api = canned.api(), retryDelayMs = 0)

class OpenAiTest {

    @Test fun diagnosticsOnlyAcceptRecognizedProviderCodes() {
        fun response(error: String) = JsonResponse(400, Json.parseToJsonElement("""{"error":$error}""").jsonObject)
        val untrusted = response("""{"code":"user@example.com","status":"secret","message":"secret"}""")
        assertEquals(ApiError.UNKNOWN, OpenAiProtocol.errorCode(untrusted))
        assertEquals(ApiError.UNKNOWN, GeminiProtocol.errorCode(untrusted))
        assertEquals(ApiError.INSUFFICIENT_QUOTA, OpenAiProtocol.errorCode(response("""{"code":"insufficient_quota"}""")))
        assertEquals(ApiError.API_KEY_INVALID, GeminiProtocol.errorCode(
            response("""{"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}""")))
    }

    private val answer = """
        {"status":"completed","output":[
          {"type":"reasoning","summary":[]},
          {"type":"web_search_call","id":"ws_1","status":"completed","action":{"type":"search","query":"haifa weather"}},
          {"type":"message","role":"assistant","content":[{"type":"output_text","text":"Rain tomorrow, 19 degrees.","annotations":[]}]}
        ],"usage":{"input_tokens":900,"output_tokens":120,"output_tokens_details":{"reasoning_tokens":60}}}
    """.trimIndent()

    @Test
    fun `sends the conversation with instructions, low effort, web search and no storage`() = runTest {
        val canned = Canned(200 to answer)
        val reply = assistant(OpenAiProtocol, canned, AiModel.GPT_LUNA).reply(CONVERSATION)

        assertEquals(Reply.Done("Rain tomorrow, 19 degrees.", TokenUsage(900, 120, AiModel.GPT_LUNA, searches = 1)), reply)
        val request = canned.requests.single()
        assertEquals("https://api.openai.com/v1/responses", request.url.toString())
        assertEquals("Bearer test-key", request.header("Authorization"))
        val body = canned.bodies.single().toString()
        assertTrue(""""model":"gpt-6-luna"""" in body)
        assertTrue(""""input":[{"role":"user","content":"Weather in Haifa?"},{"role":"assistant","content":"Sunny, 24."},{"role":"user","content":"And tomorrow?"}]""" in body)
        assertTrue(""""reasoning":{"effort":"low"}""" in body)
        assertTrue("""{"type":"web_search"}""" in body)
        assertTrue(""""type":"function","name":"navigate"""" in body)
        assertTrue(""""store":false""" in body)
        assertTrue("instructions" in body)
    }

    @Test
    fun `without web search only the app's own tools are sent`() = runTest {
        val canned = Canned(200 to answer)
        assistant(OpenAiProtocol, canned, AiModel.GPT_SOL, search = false).reply(CONVERSATION)
        val body = canned.bodies.single().toString()
        assertFalse("web_search" in body)
        assertTrue(""""name":"play_music"""" in body)
    }

    @Test
    fun `a tool call becomes an action, with or without words`() = runTest {
        val withWords = """{"status":"completed","output":[
            {"type":"message","content":[{"type":"output_text","text":"Поехали."}]},
            {"type":"function_call","call_id":"c1","name":"navigate","arguments":"{\"destination\":\"Rua Augusta 100, Lisboa\"}"}],
            "usage":{"input_tokens":10,"output_tokens":5}}"""
        val silent = """{"status":"completed","output":[
            {"type":"function_call","call_id":"c2","name":"play_music","arguments":"{\"query\":\"Kino Gruppa krovi\"}"}],
            "usage":{"input_tokens":10,"output_tokens":5}}"""
        val chat = assistant(OpenAiProtocol, Canned(200 to withWords, 200 to silent), AiModel.GPT_SOL)

        val navigate = chat.reply(CONVERSATION) as Reply.Done
        assertEquals("Поехали.", navigate.text)
        assertEquals(listOf(AssistantAction.Navigate("Rua Augusta 100, Lisboa")), navigate.actions)
        val play = chat.reply(CONVERSATION) as Reply.Done
        assertEquals("Kino Gruppa krovi", play.text)
        assertEquals(listOf(AssistantAction.PlayMusic("Kino Gruppa krovi")), play.actions)
    }

    @Test
    fun `refusals, cut-off answers and errors become spoken messages`() = runTest {
        val refusal = """{"status":"completed","output":[{"type":"message","content":[{"type":"refusal","refusal":"no"}]}]}"""
        val cutOff = """{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[{"type":"reasoning"}]}"""
        val noCredit = """{"error":{"message":"You exceeded your quota","type":"insufficient_quota","code":"insufficient_quota"}}"""
        val canned = Canned(200 to refusal, 200 to cutOff, 401 to """{"error":{"code":"invalid_api_key"}}""", 429 to noCredit, 429 to "{}")
        val chat = assistant(OpenAiProtocol, canned, AiModel.GPT_SOL)

        assertEquals(Reply.Failed("ChatGPT declined to answer that"), chat.reply(CONVERSATION))
        assertEquals(Reply.Failed("ChatGPT's answer was cut off"), chat.reply(CONVERSATION))
        assertEquals(Reply.Failed("The OpenAI API key was rejected"), chat.reply(CONVERSATION))
        assertEquals(Reply.Failed("The OpenAI account is out of credit"), chat.reply(CONVERSATION))
        assertEquals(Reply.Failed("ChatGPT's rate limit was reached. Try again in a minute"), chat.reply(CONVERSATION))
    }

    @Test
    fun `a server error is retried once`() = runTest {
        val canned = Canned(503 to "{}", 200 to answer)
        assertTrue(assistant(OpenAiProtocol, canned, AiModel.GPT_SOL).reply(CONVERSATION) is Reply.Done)

        val failing = Canned(500 to "{}", 503 to "{}")
        assertEquals(Reply.Failed("ChatGPT is busy. Try again in a minute"), assistant(OpenAiProtocol, failing, AiModel.GPT_SOL).reply(CONVERSATION))
        assertEquals(2, failing.requests.size)
    }

    @Test
    fun `no key or no network never reaches the API`() = runTest {
        val canned = Canned()
        assertEquals(Reply.Failed("Add an OpenAI API key in the phone app"), assistant(OpenAiProtocol, canned, AiModel.GPT_SOL, key = " ").reply(CONVERSATION))
        assertTrue(canned.requests.isEmpty())

        canned.failWith = IOException("no route")
        assertEquals(Reply.Failed("Can't reach ChatGPT. Check the phone's connection"), assistant(OpenAiProtocol, canned, AiModel.GPT_SOL).reply(CONVERSATION))
    }
}

class GeminiTest {

    private val answer = """
        {"candidates":[{"content":{"role":"model","parts":[{"text":"Thinking…","thought":true},{"text":"Rain tomorrow, "},{"text":"19 degrees."}]},
          "finishReason":"STOP","groundingMetadata":{"webSearchQueries":["haifa weather tomorrow","haifa rain"]}}],
         "usageMetadata":{"promptTokenCount":120,"candidatesTokenCount":20,"thoughtsTokenCount":50,"totalTokenCount":190}}
    """.trimIndent()

    @Test
    fun `sends system instruction, user and model turns, low thinking and Google Search`() = runTest {
        val canned = Canned(200 to answer)
        val reply = assistant(GeminiProtocol, canned, AiModel.GEMINI_HYDROGEN).reply(CONVERSATION)

        assertEquals(Reply.Done("Rain tomorrow, 19 degrees.", TokenUsage(120, 70, AiModel.GEMINI_HYDROGEN, searches = 2)), reply)
        val request = canned.requests.single()
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-4-hydrogen:generateContent", request.url.toString())
        assertEquals("test-key", request.header("x-goog-api-key"))
        val body = canned.bodies.single().toString()
        assertTrue(""""contents":[{"role":"user","parts":[{"text":"Weather in Haifa?"}]},{"role":"model","parts":[{"text":"Sunny, 24."}]},{"role":"user","parts":[{"text":"And tomorrow?"}]}]""" in body)
        assertTrue(""""thinkingConfig":{"thinkingLevel":"low"}""" in body)
        assertTrue("""{"google_search":{}}""" in body)
        assertTrue(""""functionDeclarations":[{"name":"navigate"""" in body)
        assertTrue(""""systemInstruction":{"parts":[{"text":""" in body)
    }

    @Test
    fun `blocked prompts and answers are declined, errors explained`() = runTest {
        val blockedPrompt = """{"promptFeedback":{"blockReason":"SAFETY"}}"""
        val blockedAnswer = """{"candidates":[{"content":{"parts":[]},"finishReason":"PROHIBITED_CONTENT"}]}"""
        val badKey = """{"error":{"code":400,"status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}"""
        val noBilling = """{"error":{"code":400,"status":"FAILED_PRECONDITION"}}"""
        val canned = Canned(200 to blockedPrompt, 200 to blockedAnswer, 400 to badKey, 400 to noBilling, 429 to "{}")
        val gemini = assistant(GeminiProtocol, canned, AiModel.GEMINI_FLASH_LITE)

        assertEquals(Reply.Failed("Gemini declined to answer that"), gemini.reply(CONVERSATION))
        assertEquals(Reply.Failed("Gemini declined to answer that"), gemini.reply(CONVERSATION))
        assertEquals(Reply.Failed("The Gemini API key was rejected"), gemini.reply(CONVERSATION))
        assertEquals(Reply.Failed("Gemini needs billing turned on for this key in Google AI Studio"), gemini.reply(CONVERSATION))
        assertEquals(Reply.Failed("Gemini's quota or rate limit was reached. Try again later"), gemini.reply(CONVERSATION))
    }

    @Test
    fun `a function call becomes an action`() = runTest {
        val call = """{"candidates":[{"content":{"parts":[{"text":"Switching."},
            {"functionCall":{"name":"set_language","args":{"language":"ru-RU"}}}]},"finishReason":"STOP"}],
            "usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5}}"""
        val reply = assistant(GeminiProtocol, Canned(200 to call), AiModel.GEMINI_HYDROGEN).reply(CONVERSATION) as Reply.Done
        assertEquals(listOf(AssistantAction.SetLanguage(SpeechLanguage.RUSSIAN)), reply.actions)
        assertEquals("Switching.", reply.text)
    }

    @Test
    fun `a model that can't combine search with the tools is asked again without search`() = runTest {
        val invalid = """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"tools"}}"""
        val canned = Canned(400 to invalid, 200 to answer)
        assertTrue(assistant(GeminiProtocol, canned, AiModel.GEMINI_HYDROGEN).reply(CONVERSATION) is Reply.Done)
        assertTrue("google_search" in canned.bodies[0].toString())
        assertFalse("google_search" in canned.bodies[1].toString())
    }
}
