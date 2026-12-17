package app.talk2ai.live

import app.talk2ai.assistant.AiModel
import app.talk2ai.assistant.AssistantTools
import app.talk2ai.assistant.TokenUsage
import app.talk2ai.settings.GeminiVoice
import kotlinx.serialization.json.*
import java.util.Base64

/** Gemini Developer API, default (minimal thinking) mode with synchronous function calls. */
internal object GeminiLiveProtocol {
    const val ENDPOINT = "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    const val FAILED = "Gemini Live disconnected. Please try again."
    const val QUOTA = "Gemini Live quota reached. Check the project's Live limits in AI Studio."
    const val REJECTED = "Check your Gemini key and Live API access in AI Studio."
    const val BUSY = "Gemini Live is busy. Try again in a minute."

    fun setup(prompt: String, voice: GeminiVoice, interrupt: Boolean) = buildJsonObject {
        putJsonObject("setup") {
            put("model", "models/" + AiModel.GEMINI_LIVE.id)
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") {
                        putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice.name) }
                    }
                }
            }
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    addJsonObject { put("text", prompt + "\nWait for the driver. Call only one function per request. The app applies it after your response finishes.") }
                }
            }
            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}
            putJsonObject("realtimeInputConfig") {
                put("activityHandling", if (interrupt) "START_OF_ACTIVITY_INTERRUPTS" else "NO_INTERRUPTION")
                putJsonObject("automaticActivityDetection") {
                    put("prefixPaddingMs", 300)
                    put("endOfSpeechSensitivity", "END_SENSITIVITY_LOW")
                    put("silenceDurationMs", 1_000)
                }
            }
            // Keep grounding out of Live sessions, including on projects with zero grounding quota.
            putJsonArray("tools") {
                addJsonObject {
                    putJsonArray("functionDeclarations") {
                        AssistantTools.ALL.forEach { spec ->
                            addJsonObject {
                                put("name", spec.name)
                                put("description", spec.description)
                                putJsonObject("parameters") {
                                    put("type", "OBJECT")
                                    putJsonObject("properties") {
                                        putJsonObject(spec.param.name) {
                                            put("type", "STRING")
                                            put("description", spec.param.description)
                                            spec.param.values?.let { values -> putJsonArray("enum") { values.forEach { add(it) } } }
                                        }
                                    }
                                    putJsonArray("required") { add(spec.param.name) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val streamEnd = buildJsonObject {
        putJsonObject("realtimeInput") { put("audioStreamEnd", true) }
    }

    fun audio(pcm: ByteArray) = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("mimeType", "audio/pcm;rate=16000")
                put("data", Base64.getEncoder().encodeToString(pcm))
            }
        }
    }

    fun acknowledge(id: String, name: String) = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                addJsonObject {
                    put("id", id)
                    put("name", name)
                    putJsonObject("response") {
                        put("result", "Queued for phone review. Do not claim a call, message or route has started or promise a particular map app. Respond briefly. Do not call another tool.")
                    }
                }
            }
        }
    }

    fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    fun audioParts(content: JsonObject): List<ByteArray> =
        content.obj("modelTurn")?.list("parts").orEmpty().mapNotNull { part ->
            val data = part.jsonObject.obj("inlineData") ?: return@mapNotNull null
            val mime = data.str("mimeType").orEmpty()
            require(mime.startsWith("audio/pcm") && ("rate=" !in mime || mime.substringAfter("rate=").substringBefore(';') == "24000"))
            Base64.getDecoder().decode(requireNotNull(data.str("data"))).also { require(it.size % 2 == 0) }
        }

    /** Paid list-price estimate for the existing monthly guard. Google decides actual billing. */
    fun usage(info: JsonObject): TokenUsage? {
        val input = info.count("promptTokenCount") + info.count("toolUsePromptTokenCount")
        val output = info.count("responseTokenCount") + info.count("thoughtsTokenCount")
        if (input + output == 0L) return null
        fun textTokens(field: String) = info.list(field).orEmpty().sumOf {
            if (it.jsonObject.str("modality") == "TEXT") it.jsonObject.count("tokenCount") else 0L
        }
        val textIn = (textTokens("promptTokensDetails") + textTokens("toolUsePromptTokensDetails")).coerceAtMost(input)
        val textOut = (textTokens("responseTokensDetails") + info.count("thoughtsTokenCount")).coerceAtMost(output)
        val model = AiModel.GEMINI_LIVE
        return TokenUsage(input, output, model, pricedUsd = model.costUsd(input - textIn, output - textOut) +
            (textIn * 0.75 + textOut * 4.5) / 1_000_000)
    }

    fun problem(code: Int?, reason: String = ""): String {
        val detail = reason.lowercase()
        return when {
            code == 429 || "quota" in detail || "resource_exhausted" in detail || "rate limit" in detail -> QUOTA
            code == 401 || code == 403 || "api key" in detail || "permission" in detail -> REJECTED
            code == 503 || code == 1013 || "overloaded" in detail -> BUSY
            code == 1008 || code == 400 || code == 404 -> "Gemini Live setup rejected. Check model access and key restrictions."
            else -> FAILED
        }
    }
}

internal fun JsonObject.str(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.obj(name: String) = get(name) as? JsonObject
internal fun JsonObject.list(name: String) = get(name) as? JsonArray
internal fun JsonObject.flag(name: String) = (get(name) as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.count(name: String) = str(name)?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
