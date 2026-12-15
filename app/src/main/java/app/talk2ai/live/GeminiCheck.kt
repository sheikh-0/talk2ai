package app.talk2ai.live

import app.talk2ai.assistant.TokenUsage
import app.talk2ai.settings.GeminiVoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Explicit phone diagnostic. Exercise setup and audio generation with no personal context or actions. */
internal suspend fun checkGeminiLive(
    open: (JsonObject) -> GeminiWire,
    voice: GeminiVoice,
    interrupt: Boolean,
    onUsage: (TokenUsage) -> Unit,
): String = try {
    withTimeoutOrNull(18_000) {
        open(GeminiLiveProtocol.setup("This is an audio test. Never call tools.", voice, interrupt)).use { wire ->
            if (wire.receive().obj("setupComplete") == null) return@use GeminiLiveProtocol.FAILED
            wire.send(buildJsonObject { putJsonObject("realtimeInput") { put("text", "Say OK once.") } })
            var audio = false
            var finished = false
            while (!finished) {
                val frame = wire.receive()
                frame.obj("usageMetadata")?.let(GeminiLiveProtocol::usage)?.let(onUsage)
                if ("toolCall" in frame || "toolCallCancellation" in frame) return@use GeminiLiveProtocol.FAILED
                val content = frame.obj("serverContent") ?: continue
                if (content.flag("interrupted")) return@use GeminiLiveProtocol.FAILED
                if (GeminiLiveProtocol.audioParts(content).any { it.isNotEmpty() }) audio = true
                finished = content.flag("turnComplete")
            }
            if (audio) "Connected. Gemini 4 Live returned audio." else "Connected, but Gemini returned no audio."
        }
    } ?: "Gemini Live test timed out."
} catch (e: GeminiFailure) {
    e.problem
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    GeminiLiveProtocol.FAILED
}
