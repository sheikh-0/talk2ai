package app.talk2ai.live

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.AssistantAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RealtimeProtocolTest {
    private val model = AiModel.GPT_REALTIME

    @Test
    fun `the session asks for 24 kHz audio both ways, a voice, turn detection, a transcript and the tools`() {
        val session = RealtimeProtocol.sessionUpdate(model, "Be brief.").toString()
        assertTrue(""""type":"session.update"""" in session)
        assertTrue(""""type":"realtime","model":"gpt-realtime-2.1","instructions":"Be brief."""" in session)
        assertTrue(""""format":{"type":"audio/pcm","rate":24000}""" in session)
        assertTrue(""""turn_detection":{"type":"semantic_vad"""" in session)
        assertTrue(""""transcription":{"model":""" in session)
        assertTrue(""""voice":"marin"""" in session)
        listOf("navigate", "play_music", "set_language", "set_answer_language", "look_up").forEach {
            assertTrue(it, """"type":"function","name":"$it"""" in session)
        }
    }

    @Test
    fun `audio goes out as base64, and tool results and replies are asked for`() {
        val pcm = byteArrayOf(1, 2, 3, 4, 5, 6)
        val append = RealtimeProtocol.append(pcm, 4)
        assertEquals("input_audio_buffer.append", append["type"]!!.jsonPrimitive.content)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), Base64.getDecoder().decode(append["audio"]!!.jsonPrimitive.content))
        assertEquals(
            """{"type":"conversation.item.create","item":{"type":"function_call_output","call_id":"c1","output":"Done."}}""",
            RealtimeProtocol.functionOutput("c1", "Done.").toString(),
        )
        assertEquals("""{"type":"response.create"}""", RealtimeProtocol.responseCreate().toString())
    }

    @Test
    fun `server events are understood`() {
        fun parse(json: String) = RealtimeProtocol.parse(json, model)
        assertEquals(LiveEvent.SpeechStarted, parse("""{"type":"input_audio_buffer.speech_started","audio_start_ms":10}"""))
        assertEquals(LiveEvent.SpeechStopped, parse("""{"type":"input_audio_buffer.speech_stopped"}"""))
        assertEquals(LiveEvent.HeardPartial("Take me"), parse("""{"type":"conversation.item.input_audio_transcription.delta","delta":"Take me"}"""))
        assertEquals(LiveEvent.Heard("Take me home"), parse("""{"type":"conversation.item.input_audio_transcription.completed","transcript":" Take me home "}"""))
        val audio = parse("""{"type":"response.output_audio.delta","delta":"${Base64.getEncoder().encodeToString(byteArrayOf(7, 8))}"}""")
        assertArrayEquals(byteArrayOf(7, 8), (audio as LiveEvent.Audio).pcm)
        assertEquals(LiveEvent.Said("On our way."), parse("""{"type":"response.output_audio_transcript.done","transcript":"On our way."}"""))
        val call = parse("""{"type":"response.function_call_arguments.done","name":"navigate","call_id":"c9","arguments":"{\"destination\":\"Rua Augusta 100, Lisboa\"}"}""") as LiveEvent.Call
        assertEquals("c9", call.callId)
        assertEquals(AssistantAction.Navigate("Rua Augusta 100, Lisboa"), RealtimeProtocol.action(call))
        assertNull(RealtimeProtocol.action(call.copy(name = RealtimeProtocol.LOOK_UP)))
        assertEquals(LiveEvent.Failed("invalid_api_key", "bad key"), parse("""{"type":"error","error":{"type":"invalid_request_error","code":"invalid_api_key","message":"bad key"}}"""))
        assertEquals(LiveEvent.Ignored, parse("""{"type":"rate_limits.updated"}"""))
        assertEquals(LiveEvent.Ignored, parse("not json"))
    }

    @Test
    fun `a finished response is priced by audio, text and cached tokens`() {
        val done = RealtimeProtocol.parse(
            """{"type":"response.done","response":{"status":"completed","usage":{"input_tokens":1500,"output_tokens":600,
              "input_token_details":{"audio_tokens":1000,"text_tokens":500,"cached_tokens":400,"cached_tokens_details":{"audio_tokens":300,"text_tokens":100}},
              "output_token_details":{"audio_tokens":500,"text_tokens":100}}}}""",
            model,
        ) as LiveEvent.ResponseDone
        assertEquals("completed", done.status)
        val usage = done.usage!!
        assertEquals(1500, usage.inputTokens)
        assertEquals(600, usage.outputTokens)
        // 700 fresh audio x $32 + 300 cached audio x $0.40 + 400 fresh text x $4 + 100 cached text x $0.40
        // + 500 audio out x $64 + 100 text out x $24, per million
        val expected = (700 * 32.0 + 300 * 0.40 + 400 * 4.0 + 100 * 0.40 + 500 * 64.0 + 100 * 24.0) / 1_000_000
        assertEquals(expected, usage.costUsd, 1e-12)
        val mini = RealtimeProtocol.usage(Json.parseToJsonElement("""{"input_tokens":0,"output_tokens":1000,"output_token_details":{"audio_tokens":1000}}""").jsonObject, AiModel.GPT_REALTIME_MINI)
        assertEquals(20.0 / 1000, mini.costUsd, 1e-12)
    }

    @Test
    fun `failed connections and errors are explained`() {
        assertEquals("The OpenAI API key was rejected", RealtimeConversation.connectMessage(401))
        assertEquals(RealtimeConversation.MSG_UNREACHABLE, RealtimeConversation.connectMessage(null))
        assertEquals("The OpenAI account is out of credit", RealtimeConversation.errorMessage("insufficient_quota"))
        assertEquals(RealtimeConversation.MSG_FAILED, RealtimeConversation.errorMessage("something_new"))
    }
}
