package app.talk2ai.assistant.http

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An HTTP status and the JSON body that came with it (null when the body wasn't a JSON object). */
data class JsonResponse(val status: Int, val body: JsonObject?) {
    val ok: Boolean get() = status in OK_STATUSES

    private companion object {
        val OK_STATUSES = 200..299
    }
}

/** Sends JSON or query parameters and reads JSON back. Cancelling the coroutine cancels the HTTP call. */
class JsonApi(private val client: OkHttpClient = defaultClient()) {

    /** Throws [IOException] when the server can't be reached. */
    suspend fun post(url: String, headers: Map<String, String>, body: JsonObject): JsonResponse {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .post(body.toString().toRequestBody(JSON))
            .build()
        return client.newCall(request).await().use { response ->
            JsonResponse(response.code, parse(response.body.string()))
        }
    }

    /** GET with query [params]; throws [IOException] when the server can't be reached. */
    suspend fun get(url: String, headers: Map<String, String>, params: Map<String, String> = emptyMap()): JsonResponse {
        val target = url.toHttpUrl().newBuilder().apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
        val request = Request.Builder()
            .url(target)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .get()
            .build()
        return client.newCall(request).await().use { response ->
            JsonResponse(response.code, parse(response.body.string()))
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, _, _ -> response.close() }
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            },
        )
    }

    private fun parse(text: String): JsonObject? =
        runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()

    companion object {
        private val JSON = "application/json".toMediaType()
        private const val CONNECT_TIMEOUT_SEC = 15L

        /** A searching answer can take a while; the user can always tap stop. */
        private const val CALL_TIMEOUT_SEC = 90L

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }
}

/** Small readers for the parts of a response we need; null when absent or of another type. */
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): List<JsonElement> = (this as? kotlinx.serialization.json.JsonArray).orEmpty()
internal fun JsonElement?.str(): String? = (this as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.long(): Long? = (this as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
internal fun JsonElement?.bool(): Boolean = (this as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
