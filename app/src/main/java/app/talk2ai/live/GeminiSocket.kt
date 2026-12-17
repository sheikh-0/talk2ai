package app.talk2ai.live

import app.talk2ai.diagnostics.Event as Trace
import java.io.Closeable
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

internal class GeminiFailure(val problem: String) : Exception(problem)

internal interface GeminiWire : Closeable {
    suspend fun receive(): JsonObject
    fun send(message: JsonObject)
}

/** The dedicated client has no request logging or redirects. Never log the request URL or close reason. */
internal class GeminiSocket(
    client: OkHttpClient,
    key: String,
    setup: JsonObject,
) : GeminiWire {
    private val frames = Channel<String>(256)
    private fun fail(problem: String) {
        frames.close(GeminiFailure(problem))
    }

    private val socket = client.newBuilder().followRedirects(false).followSslRedirects(false).build().newWebSocket(
        Request.Builder().url(GeminiLiveProtocol.ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("key", key.trim()).build()).build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Trace.LIVE_CONNECTED("status" to response.code)
                if (!webSocket.send(setup.toString())) fail(GeminiLiveProtocol.FAILED)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (frames.trySend(text).isFailure) fail(GeminiLiveProtocol.FAILED)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Trace.LIVE_CLOSING("code" to code)
                fail(GeminiLiveProtocol.problem(code, reason))
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Trace.LIVE_ERROR("status" to response?.code, "error" to t)
                fail(if (response == null) "Can't reach Gemini Live. Check the phone's connection."
                    else GeminiLiveProtocol.problem(response.code))
            }
        },
    )

    override suspend fun receive(): JsonObject {
        val frame = GeminiLiveProtocol.parse(frames.receive())
        frame.obj("error")?.let {
            Trace.LIVE_ERROR("code" to it.str("code")?.toIntOrNull())
            throw GeminiFailure(GeminiLiveProtocol.problem(it.str("code")?.toIntOrNull(),
                it.str("status").orEmpty() + " " + it.str("message").orEmpty()))
        }
        if ("goAway" in frame) throw GeminiFailure("Gemini Live session ended. Start a new conversation.")
        return frame
    }

    override fun send(message: JsonObject) {
        // Bound latency when mobile connectivity stalls. Never queue minutes of old microphone audio.
        if (socket.queueSize() > 128_000L || !socket.send(message.toString())) throw GeminiFailure(GeminiLiveProtocol.FAILED)
    }

    override fun close() {
        Trace.LIVE_CLOSED()
        frames.cancel()
        if (!socket.close(1000, null)) socket.cancel()
    }
}
