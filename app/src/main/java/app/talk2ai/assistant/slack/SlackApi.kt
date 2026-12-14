package app.talk2ai.assistant.slack

import app.talk2ai.assistant.http.JsonApi
import app.talk2ai.assistant.http.JsonResponse
import app.talk2ai.assistant.http.arr
import app.talk2ai.assistant.http.bool
import app.talk2ai.assistant.http.obj
import app.talk2ai.assistant.http.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One Slack message, as far as we need it. [ts] is Slack's id and also its time. */
data class SlackMessage(val ts: String, val user: String?, val text: String, val fromBot: Boolean)

/** A Slack user with the names Slack knows it by. */
data class SlackUser(val id: String, val isBot: Boolean, val names: List<String>)

/** Slack answered `ok: false` (or not at all as JSON); [code] is Slack's error code, never text from the user. */
class SlackError(val code: String, val needed: String? = null) : Exception(code)

/**
 * The few Slack Web API methods Dot needs, called with the user's own token, so messages are
 * sent as the user. Throws [SlackError] for Slack errors and IOException when Slack can't be reached.
 */
class SlackApi(private val api: JsonApi, private val token: String) {
    /** Who the token belongs to. */
    suspend fun myUserId(): String = call(api.post("$BASE/auth.test", auth(), JsonObject(emptyMap()))).let {
        it["user_id"].str() ?: throw SlackError("no_user_id")
    }

    /** The user's direct-message conversations: channel id to the other person's user id. */
    suspend fun directMessages(): Map<String, String> =
        call(api.get("$BASE/conversations.list", auth(), mapOf("types" to "im", "limit" to PAGE)))["channels"].arr()
            .mapNotNull { it.obj() }
            .mapNotNull { im -> im["id"].str()?.let { id -> im["user"].str()?.let { id to it } } }
            .toMap()

    suspend fun user(id: String): SlackUser {
        val user = call(api.get("$BASE/users.info", auth(), mapOf("user" to id)))["user"].obj() ?: throw SlackError("no_user")
        val profile = user["profile"].obj()
        val names = listOfNotNull(user["name"].str(), user["real_name"].str(), profile?.get("display_name").str(), profile?.get("real_name").str())
        return SlackUser(id, user["is_bot"].bool(), names.filter(String::isNotBlank))
    }

    /** Posts [text] to [channel] as the user; returns the new message's ts. */
    suspend fun post(channel: String, text: String): String {
        val body = buildJsonObject {
            put("channel", channel)
            put("text", text)
        }
        return call(api.post("$BASE/chat.postMessage", auth(), body))["ts"].str() ?: throw SlackError("no_ts")
    }

    /** Messages in [channel] after [after] (exclusive), oldest first. */
    suspend fun messagesAfter(channel: String, after: String): List<SlackMessage> =
        messages(api.get("$BASE/conversations.history", auth(), mapOf("channel" to channel, "oldest" to after, "limit" to PAGE)))
            .filter { isAfter(it.ts, after) }

    /** Replies in the thread started by [parent] (Slack lists the parent first; it is left out). */
    suspend fun threadReplies(channel: String, parent: String): List<SlackMessage> =
        messages(api.get("$BASE/conversations.replies", auth(), mapOf("channel" to channel, "ts" to parent, "limit" to PAGE)))
            .filter { it.ts != parent }

    private fun messages(response: JsonResponse): List<SlackMessage> =
        call(response)["messages"].arr().mapNotNull { it.obj() }.mapNotNull { m ->
            val ts = m["ts"].str() ?: return@mapNotNull null
            SlackMessage(ts, m["user"].str(), m["text"].str().orEmpty(), fromBot = m["bot_id"].str() != null)
        }.sortedBy { it.ts.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO }

    private fun call(response: JsonResponse): JsonObject {
        val body = response.body
        if (response.status == STATUS_TOO_MANY) throw SlackError("ratelimited")
        if (body == null) throw SlackError("http_${response.status}")
        if (!body["ok"].bool()) throw SlackError(body["error"].str() ?: "unknown", body["needed"].str())
        return body
    }

    private fun auth() = mapOf("Authorization" to "Bearer $token")

    private companion object {
        const val BASE = "https://slack.com/api"
        const val PAGE = "200"
        const val STATUS_TOO_MANY = 429
    }
}

/** Slack timestamps are decimal seconds ("1765650000.123456"); compare them as numbers. */
fun isAfter(ts: String, other: String): Boolean {
    val a = ts.toBigDecimalOrNull() ?: return false
    val b = other.toBigDecimalOrNull() ?: return true
    return a > b
}
