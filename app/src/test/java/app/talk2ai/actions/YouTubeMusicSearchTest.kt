package app.talk2ai.actions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeMusicSearchTest {
    /** The shape of a songs search response (Dec 2026), cut down. */
    private val response = Json.parseToJsonElement("""
        {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
          {"musicShelfRenderer":{"contents":[
            {"musicResponsiveListItemRenderer":{
              "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[]}}},
              "overlay":{"musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":{"playNavigationEndpoint":{"watchEndpoint":{"videoId":"OVERLAY0000"}}}}}},
              "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Группа крови"}]}}}],
              "playlistItemData":{"videoId":"xtxjm7ciwmc"}}},
            {"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"EByofhvVRco"}}}
          ]}}]}}}}]}}}
    """).jsonObject

    @Test
    fun `the first song's video id is picked`() {
        assertEquals("xtxjm7ciwmc", YouTubeMusicSearch.firstSong(response))
    }

    @Test
    fun `no results or no response give nothing`() {
        assertNull(YouTubeMusicSearch.firstSong(Json.parseToJsonElement("""{"contents":{}}""").jsonObject))
        assertNull(YouTubeMusicSearch.firstSong(null))
    }

    @Test
    fun `the request searches songs for the query, and the link starts a radio`() {
        val body = YouTubeMusicSearch.body("кино группа крови").toString()
        assertTrue(""""query":"кино группа крови"""" in body)
        assertTrue(""""clientName":"WEB_REMIX"""" in body)
        assertEquals("https://music.youtube.com/watch?v=xtxjm7ciwmc&list=RDAMVMxtxjm7ciwmc", YouTubeMusicSearch.watchLink("xtxjm7ciwmc"))
    }
}
