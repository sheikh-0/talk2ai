package app.talk2ai.assistant.slack

import app.talk2ai.assistant.http.JsonApi
import app.talk2ai.assistant.http.JsonResponse
import app.talk2ai.assistant.http.arr
import app.talk2ai.assistant.http.bool
import app.talk2ai.assistant.http.obj
import app.talk2ai.assistant.http.str
import kotlinx.serialization.json.JsonObject

/**
 * One Slack message, as far as we need it. [ts] is Slack's id and also its time; [latestReply]
 * is the newest reply's ts when the message starts a thread.
 */
data class SlackMessage(val ts: String, val user: String?, val text: String, val latestReply: String? = null)

/** A Slack user with the names Slack knows it by. */
data class SlackUser(val id: String, val isBot: Boolean, val names: List<String>)

/** Slack answered `ok: false` (or not at all as JSON); [code] is Slack's error code, never text from the user. */
class SlackError(val code: String, val needed: String? = null) : Exception(code)

/**
 * The few Slack Web API methods Dot needs, read-only, called with the user's own token. (Dot
 * ignores messages posted through the API, which Slack marks as sent by an app, so questions go
 * through the Slack app's notification reply instead.) Throws [SlackError] for Slack errors and IOException when Slack can't be reached.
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
        // Slack "agents" such as a dot may be app users rather than classic bots.
        return SlackUser(id, user["is_bot"].bool() || user["is_app_user"].bool(), names.filter(String::isNotBlank))
    }

    /** The newest top-level messages in [channel], oldest first, with their thread activity. */
    suspend fun recent(channel: String): List<SlackMessage> =
        messages(api.get("$BASE/conversations.history", auth(), mapOf("channel" to channel, "limit" to RECENT)))

    /** Replies in the thread started by [parent] (Slack lists the parent first; it is left out). */
    suspend fun threadReplies(channel: String, parent: String): List<SlackMessage> =
        messages(api.get("$BASE/conversations.replies", auth(), mapOf("channel" to channel, "ts" to parent, "limit" to PAGE)))
            .filter { it.ts != parent }

    private fun messages(response: JsonResponse): List<SlackMessage> =
        call(response)["messages"].arr().mapNotNull { it.obj() }.mapNotNull { m ->
            val ts = m["ts"].str() ?: return@mapNotNull null
            SlackMessage(ts, m["user"].str(), m["text"].str().orEmpty(), latestReply = m["latest_reply"].str())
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
        const val RECENT = "20"
        const val STATUS_TOO_MANY = 429
    }
}

/** Slack timestamps are decimal seconds ("1765650000.123456"); compare them as numbers. */
fun isAfter(ts: String, other: String): Boolean {
    val a = ts.toBigDecimalOrNull() ?: return false
    val b = other.toBigDecimalOrNull() ?: return true
    return a > b
}
