package app.talk2ai.live

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.AssistantTools
import app.talk2ai.assistant.TokenUsage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * OpenAI's Realtime API (speech to speech over a WebSocket, GA interface, checked 2026-12):
 * the messages the app sends and what it makes of the ones it gets. Pure, so it is tested.
 */
object RealtimeProtocol {
    const val URL = "wss://api.openai.com/v1/realtime?model="

    /** PCM 16-bit mono at this rate, both ways: the only PCM rate the API takes. */
    const val SAMPLE_RATE = 24_000

    /** Looks something up on the web for the voice model, which can't search by itself. */
    const val LOOK_UP = "look_up"

    private const val VOICE = "marin"
    private const val TRANSCRIBER = "gpt-4o-mini-transcribe"

    /** The session: instructions, voice, audio formats, turn detection, transcription and tools. */
    fun sessionUpdate(instructions: String, search: Boolean = true): JsonObject = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            // The connection URL already selects the model for the lifetime of the socket.
            put("instructions", instructions)
            putJsonArray("output_modalities") { add(JsonPrimitive("audio")) }
            putJsonObject("audio") {
                putJsonObject("input") {
                    putJsonObject("format") { pcm() }
                    // Semantic turn detection waits for a finished thought, not just a pause.
                    putJsonObject("turn_detection") {
                        put("type", "semantic_vad")
                        put("eagerness", "medium")
                    }
                    putJsonObject("noise_reduction") { put("type", "far_field") }
                    // A transcript of what the user said, for the car screen.
                    putJsonObject("transcription") { put("model", TRANSCRIBER) }
                }
                putJsonObject("output") {
                    putJsonObject("format") { pcm() }
                    put("voice", VOICE)
                }
            }
            putJsonArray("tools") {
                (if (search) AssistantTools.ALL + LOOK_UP_SPEC else AssistantTools.ALL).forEach { spec ->
                    add(
                        buildJsonObject {
                            put("type", "function")
                            put("name", spec.name)
                            put("description", spec.description)
                            put("parameters", AssistantTools.schema(spec))
                        },
                    )
                }
            }
        }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.pcm() {
        put("type", "audio/pcm")
        put("rate", SAMPLE_RATE)
    }

    private val LOOK_UP_SPEC = AssistantTools.Spec(
        LOOK_UP,
        "Search the web for current or local information you don't know: weather, traffic, news, opening " +
            "hours, prices, sports results, or the address of a business or place. Returns a short answer.",
        AssistantTools.Param("question", "A complete, self-contained question, with the town or area when it matters."),
    )

    /** Some of the microphone's audio (24 kHz PCM). */
    fun append(pcm: ByteArray, length: Int = pcm.size): JsonObject = buildJsonObject {
        put("type", "input_audio_buffer.append")
        put("audio", Base64.getEncoder().encodeToString(if (length == pcm.size) pcm else pcm.copyOf(length)))
    }

    /** The result of a tool call, for the model to talk about. */
    fun functionOutput(callId: String, output: String): JsonObject = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "function_call_output")
            put("call_id", callId)
            put("output", output)
        }
    }

    /** Asks for a spoken answer, after tool results. */
    fun responseCreate(): JsonObject = buildJsonObject { put("type", "response.create") }

    /** What a server message means for the conversation. */
    fun parse(text: String, model: AiModel): LiveEvent {
        val event = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (_: IllegalArgumentException) {
            return LiveEvent.Ignored
        }
        return when (event.str("type")) {
            "session.updated" -> LiveEvent.Ready
            "input_audio_buffer.speech_started" -> LiveEvent.SpeechStarted
            "input_audio_buffer.speech_stopped" -> LiveEvent.SpeechStopped(event.str("item_id"))
            "conversation.item.input_audio_transcription.delta" -> LiveEvent.HeardPartial(event.str("delta").orEmpty())
            "conversation.item.input_audio_transcription.completed" -> LiveEvent.Heard(event.str("transcript").orEmpty().trim(), event.str("item_id"))
            "conversation.item.input_audio_transcription.failed" -> LiveEvent.Heard("", event.str("item_id"))
            "response.output_audio.delta" -> event.str("delta")
                ?.let { LiveEvent.Audio(Base64.getDecoder().decode(it)) } ?: LiveEvent.Ignored
            "response.output_audio_transcript.done" -> LiveEvent.Said(event.str("transcript").orEmpty().trim())
            "response.function_call_arguments.done" -> LiveEvent.Call(
                name = event.str("name").orEmpty(),
                callId = event.str("call_id").orEmpty(),
                arguments = event.str("arguments")?.let(::parseObject),
            )
            "response.done" -> responseDone(event["response"] as? JsonObject, model)
            "error" -> (event["error"] as? JsonObject).let {
                LiveEvent.Failed(code = it?.str("code"), message = it?.str("message"))
            }
            else -> LiveEvent.Ignored
        }
    }

    /** A tool call as an app action; null for [LOOK_UP] or anything unknown. */
    fun action(call: LiveEvent.Call): AssistantAction? = AssistantTools.action(call.name, call.arguments)

    private fun responseDone(response: JsonObject?, model: AiModel): LiveEvent.ResponseDone {
        val details = response?.get("status_details") as? JsonObject
        // Only final items are authoritative. Streaming arguments can finish even on cancellation.
        val output = response?.get("output") as? kotlinx.serialization.json.JsonArray
        val calls = output.orEmpty().filterIsInstance<JsonObject>().filter { it.str("type") == "function_call" }
        val completed = response?.str("status") == "completed" &&
            calls.all { it.str("status") == "completed" && !it.str("call_id").isNullOrBlank() }
        return LiveEvent.ResponseDone(
            id = response?.str("id"),
            calls = if (completed) calls.map { item ->
                LiveEvent.Call(item.str("name").orEmpty(), item.str("call_id").orEmpty(), item.str("arguments")?.let(::parseObject))
            } else emptyList(),
            status = if (!completed && calls.isNotEmpty()) "incomplete" else response?.str("status"),
            reason = details?.str("reason"),
            usage = (response?.get("usage") as? JsonObject)?.let { usage(it, model) },
        )
    }

    /**
     * What a response cost: audio and text tokens are priced apart, and cached input (the
     * conversation so far, sent again with every turn) costs a fraction of fresh input.
     */
    fun usage(usage: JsonObject, model: AiModel): TokenUsage {
        val input = usage["input_token_details"] as? JsonObject
        val cached = input?.get("cached_tokens_details") as? JsonObject
        val output = usage["output_token_details"] as? JsonObject
        val prices = LivePrices.of(model)
        val cachedAudio = cached.num("audio_tokens")
        val cachedText = cached.num("text_tokens")
        val freshAudio = (input.num("audio_tokens") - cachedAudio).coerceAtLeast(0)
        val freshText = (input.num("text_tokens") - cachedText).coerceAtLeast(0)
        val usd = (
            freshAudio * prices.audioIn + cachedAudio * prices.cachedAudioIn +
                freshText * prices.textIn + cachedText * prices.cachedTextIn +
                output.num("audio_tokens") * prices.audioOut + output.num("text_tokens") * prices.textOut
            ) / TOKENS_PER_PRICE
        return TokenUsage(usage.num("input_tokens"), usage.num("output_tokens"), model, pricedUsd = usd)
    }

    private fun parseObject(text: String): JsonObject? = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject?.num(key: String): Long = (this?.get(key) as? JsonPrimitive)?.longOrNull ?: 0

    private const val TOKENS_PER_PRICE = 1_000_000.0
}

/** Realtime list prices, USD per million tokens (checked 2026-12 on OpenAI's pricing page). */
internal data class LivePrices(
    val audioIn: Double,
    val cachedAudioIn: Double,
    val audioOut: Double,
    val textIn: Double,
    val cachedTextIn: Double,
    val textOut: Double,
) {
    companion object {
        fun of(model: AiModel): LivePrices = when (model) {
            AiModel.GPT_REALTIME_MINI -> LivePrices(10.0, 0.30, 20.0, 0.60, 0.06, 2.40)
            else -> LivePrices(32.0, 0.40, 64.0, 4.0, 0.40, 24.0)
        }
    }
}

/** A server message, as far as the conversation cares. */
sealed interface LiveEvent {
    data object SpeechStarted : LiveEvent
    data object Ready : LiveEvent
    data class SpeechStopped(val id: String?) : LiveEvent
    data class HeardPartial(val delta: String) : LiveEvent
    data class Heard(val text: String, val id: String? = null) : LiveEvent
    class Audio(val pcm: ByteArray) : LiveEvent
    data class Said(val text: String) : LiveEvent
    data class Call(val name: String, val callId: String, val arguments: JsonObject?) : LiveEvent
    data class ResponseDone(val status: String?, val reason: String?, val usage: TokenUsage?, val id: String? = null, val calls: List<Call> = emptyList()) : LiveEvent
    data class Failed(val code: String?, val message: String?) : LiveEvent
    data object Ignored : LiveEvent
}
