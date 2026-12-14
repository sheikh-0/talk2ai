package app.talk2ai.actions

import app.talk2ai.assistant.http.JsonApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException

/**
 * Finds the song YouTube Music would play for a spoken request, through the search its own web
 * player uses (no key needed; unofficial, so it can change). Only the query is sent.
 */
class YouTubeMusicSearch(private val api: JsonApi = JsonApi()) {

    /** The best matching song's video ID, or null when nothing was found or the search failed. */
    suspend fun find(query: String): String? = try {
        val response = api.post(URL, HEADERS, body(query))
        if (response.ok) firstSong(response.body) else null
    } catch (_: IOException) {
        null
    }

    companion object {
        private const val URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
        private val HEADERS = mapOf("Origin" to "https://music.youtube.com")
        private const val CLIENT_VERSION = "1.20241211.01.00"

        /** Search filter: songs only. */
        private const val SONGS = "EgWKAQIIAWoKEAkQBRAKEAMQBA=="

        fun body(query: String): JsonObject = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", CLIENT_VERSION)
                    put("hl", "en")
                }
            }
            put("query", query)
            put("params", SONGS)
        }

        /** The first song in a search response: a list item's video ID, else the first video ID anywhere. */
        fun firstSong(response: JsonObject?): String? {
            response ?: return null
            return find(response) { it["musicResponsiveListItemRenderer"]?.let(::itemVideoId) }
                ?: find(response) { (it["videoId"] as? JsonPrimitive)?.content?.takeIf(::isVideoId) }
        }

        fun watchLink(videoId: String) = "https://music.youtube.com/watch?v=$videoId&list=RDAMVM$videoId"

        private fun itemVideoId(item: JsonElement): String? =
            (((item as? JsonObject)?.get("playlistItemData") as? JsonObject)?.get("videoId") as? JsonPrimitive)
                ?.content?.takeIf(::isVideoId)

        private fun isVideoId(id: String) = id.length == VIDEO_ID_LENGTH && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

        /** Depth-first search for the first object [pick] returns something for. */
        private fun find(element: JsonElement, pick: (JsonObject) -> String?): String? = when (element) {
            is JsonObject -> pick(element) ?: element.values.firstNotNullOfOrNull { find(it, pick) }
            is JsonArray -> element.firstNotNullOfOrNull { find(it, pick) }
            else -> null
        }

        private const val VIDEO_ID_LENGTH = 11
    }
}
