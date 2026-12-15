package app.talk2ai.live

import app.talk2ai.assistant.AssistantAction
import app.talk2ai.assistant.AssistantPrompt
import app.talk2ai.settings.GeminiVoice
import app.talk2ai.talk.LiveEvents
import app.talk2ai.voice.AudioInput
import app.talk2ai.voice.AudioStream
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

/** Opt-in JVM smoke test. Key only on stdin. Never connects during ordinary unit tests.
 * Pass a synthetic 16 kHz mono PCM16 file. No real microphone, saved profile, location or actions.
 */
object GeminiLiveProbe {
    @JvmStatic fun main(args: Array<String>) {
        val loopback = args.getOrNull(1)?.toInt()
        val key = if (loopback != null) "fixture" else requireNotNull(readlnOrNull()?.trim()?.takeIf(String::isNotEmpty)) {
            "Key required on stdin"
        }
        val pcm = File(args.first()).readBytes()
        val client = OkHttpClient.Builder().apply {
            if (loopback != null) addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.newBuilder().scheme("http").host("127.0.0.1").port(loopback).build()
                chain.proceed(request.newBuilder().url(url).build())
            }
        }.build()
        var bytes = 0
        var questions = 0
        var answers = 0
        var tools = 0
        val events = object : LiveEvents {
            override fun listening() { println("Session ready") }
            override fun thinking() {}
            override fun speaking() {}
            override fun partial(text: String) {}
            override fun heard(text: String) { questions++ }
            override fun said(text: String) { answers++ }
            override suspend fun act(action: AssistantAction): String? { tools++; return null }
        }
        try {
            val conversation = GeminiLiveConversation(
                open = { GeminiSocket(client, key, it) },
                input = AudioInput {
                    object : AudioStream {
                        var offset = 0
                        override fun read(buffer: ByteArray): Int {
                            buffer.fill(0)
                            val end = (offset + buffer.size).coerceAtMost(pcm.size)
                            pcm.copyInto(buffer, 0, offset, end)
                            offset = end
                            Thread.sleep(buffer.size / 32L)
                            return buffer.size
                        }
                        override fun close() {}
                    }
                },
                instructions = { AssistantPrompt.system(LocalDate.now(), "English", webSearch = false, live = true) },
                voice = GeminiVoice.Zephyr, interrupt = true, followUp = { false }, blocked = { null },
                onUsage = { println("Usage in=${it.inputTokens} out=${it.outputTokens}") },
                output = { object : VoiceOutput {
                    override fun play(pcm: ByteArray) { bytes += pcm.size }
                    override suspend fun awaitPlayed() {}
                    override fun close() {}
                } },
            )
            val error = runBlocking { conversation.run(emptyList(), events) }
            println("Audio bytes=$bytes questions=$questions answers=$answers simulated actions=$tools")
            check(error == null) { error.orEmpty() }
            check(bytes > 0 && questions == 1 && answers == 1)
        } finally {
            client.dispatcher.executorService.shutdownNow()
            client.connectionPool.evictAll()
        }
    }
}
