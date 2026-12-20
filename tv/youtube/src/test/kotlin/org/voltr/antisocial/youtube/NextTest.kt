package org.voltr.antisocial.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.voltr.antisocial.core.VideoDetails
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The parts of a real /next answer (WEB client, 2026-12-19) that the video page reads. */
private val NEXT = Json.parseToJsonElement("""
{"contents": {"twoColumnWatchNextResults": {"results": {"results": {"contents": [
  {"videoPrimaryInfoRenderer": {
    "title": {"runs": [{"text": "Stealth is so much "}, {"text": "weirder than I thought..."}]},
    "viewCount": {"videoViewCountRenderer": {"viewCount": {"simpleText": "9,955,723 views"}}},
    "dateText": {"simpleText": "Dec 7, 2026"},
    "videoActions": {"menuRenderer": {"topLevelButtons": [{"segmentedLikeDislikeButtonViewModel": {"likeButtonViewModel":
      {"likeButtonViewModel": {"toggleButtonViewModel": {"toggleButtonViewModel": {"defaultButtonViewModel":
        {"buttonViewModel": {"iconName": "LIKE", "title": "102K"}}}}}}}}]}}}},
  {"videoSecondaryInfoRenderer": {
    "owner": {"videoOwnerRenderer": {"title": {"runs": [{"text": "Veritasium", "navigationEndpoint":
      {"browseEndpoint": {"browseId": "UCHnyfMqiRRG1u-2MsSQLbXA", "canonicalBaseUrl": "/@veritasium"}}}]}}},
    "attributedDescription": {"content": "Can you hide 20 tonnes of flying metal from radar?\n0:00 Intro https://ve42.co/NHER"}}},
  {"itemSectionRenderer": {}}
]}}}}}
""").jsonObject

class NextTest {
    @Test
    fun `the video page's details are read from a next answer`() {
        val next = parseNext(NEXT)
        assertEquals("Stealth is so much weirder than I thought...", next.title)
        assertEquals("Veritasium", next.channel)
        assertEquals("UCHnyfMqiRRG1u-2MsSQLbXA", next.channelId)
        assertEquals("Can you hide 20 tonnes of flying metal from radar?\n0:00 Intro https://ve42.co/NHER", next.description)
        assertEquals(9_955_723L, next.views)
        assertEquals(102_000L, next.likes)
        assertEquals("2026-12-07", next.uploaded)
    }

    @Test
    fun `an answer without them leaves them empty`() {
        val next = parseNext(Json.parseToJsonElement("""{"contents": {}}""").jsonObject)
        assertNull(next.title)
        assertNull(next.views)
    }

    @Test
    fun `counts and dates`() {
        assertEquals(0L, parseCount("No views"))
        assertEquals(1_200_000L, parseCount("1.2M"))
        assertEquals(1L, parseCount("1 view"))
        assertNull(parseDate("Premiered 3 hours ago"))
    }

    // The signed-in TV /player answer has the id, channel id and length, and nothing else.
    private val fromPlayer = VideoDetails(id = "abcdefghijk", title = "", channel = "", channelId = "UCplayer", durationSeconds = 61)

    @Test
    fun `next fills what the player left empty`() {
        val merged = mergeDetails(fromPlayer, parseNext(NEXT), "abcdefghijk")
        assertEquals("Stealth is so much weirder than I thought...", merged.title)
        assertEquals("Veritasium", merged.channel)
        // The player's own value wins when it has one.
        assertEquals("UCplayer", merged.channelId)
        assertEquals(61L, merged.durationSeconds)
        assertEquals(9_955_723L, merged.views)
    }

    @Test
    fun `a failed next leaves the old empty values and doesn't stop playback`() {
        val merged = mergeDetails(fromPlayer, null, "abcdefghijk")
        assertEquals("", merged.title)
        assertEquals("", merged.channel)
        assertEquals("UCplayer", merged.channelId)
        assertEquals(61L, merged.durationSeconds)
    }

    @Test
    fun `the player's values win when it has them`() {
        val merged = mergeDetails(fromPlayer.copy(title = "From player", views = 5), parseNext(NEXT), "abcdefghijk")
        assertEquals("From player", merged.title)
        assertEquals(5L, merged.views)
    }
}
