package org.voltr.antisocial.youtube

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class OpeningTest {
    private val youtube = FakeYouTube()

    @Test
    fun `a new player is downloaded once, for the timestamp and the solver both`() = runBlocking {
        val streams = youtube.app().streams("abcdefghijk")
        assertEquals("https://v.example/video?n=scrambled-solved", streams.video.single().url)
        assertEquals(1, youtube.downloads())
        assertEquals(1, youtube.js.preparations)
    }

    @Test
    fun `an unchanged player isn't downloaded after a restart`() = runBlocking {
        youtube.app().streams("abcdefghijk")
        youtube.app().streams("abcdefghijk")
        assertEquals(1, youtube.downloads())
        assertEquals(2, youtube.count("/tv"))
        assertEquals(1, youtube.js.preparations)
    }

    @Test
    fun `a changed player is downloaded again`() = runBlocking {
        youtube.app().streams("abcdefghijk")
        youtube.player = "two"
        youtube.app().streams("abcdefghijk")
        assertEquals(2, youtube.downloads())
        assertEquals(2, youtube.js.preparations)
    }
}

class DetailsTest {
    private val youtube = FakeYouTube()

    @Test
    fun `the streams don't wait for a slow next, and its details still arrive`() = runBlocking {
        youtube.next = CountDownLatch(1)
        val streams = withTimeout(5_000) { youtube.app().streams("abcdefghijk") }
        assertEquals("", streams.details.title)
        assertEquals("UCplayer", streams.details.channelId)
        val full = streams.fullDetails!!
        assertFalse(full.isCompleted)
        youtube.next.countDown()
        with(full.await()) {
            assertEquals("A title", title)
            assertEquals("A channel", channel)
            assertEquals("A description", description)
            assertEquals("UCplayer", channelId)
        }
    }

    @Test
    fun `a failed next leaves the details empty and the video playable`() = runBlocking {
        youtube.nextFails = true
        val streams = youtube.app().streams("abcdefghijk")
        assertEquals(1, streams.video.size)
        // Already there if /next failed before the streams were ready, otherwise on its way.
        val details = streams.fullDetails?.await() ?: streams.details
        assertEquals("", details.title)
        assertEquals(61L, details.durationSeconds)
    }
}
