package org.voltr.antisocial.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

class WarmUpTest {
    private val youtube = FakeYouTube()

    @Test
    fun `a video opened after warming up finds everything ready`() = runBlocking {
        val app = youtube.app()
        app.warmUp()
        app.streams("abcdefghijk")
        assertEquals(1, youtube.count("/tv"))
        assertEquals(1, youtube.downloads())
        assertEquals(1, youtube.js.preparations)
    }

    @Test
    fun `a video opened while warming up waits for the same preparation`() = runBlocking {
        youtube.js.preparing = CountDownLatch(1)
        val app = youtube.app()
        val warming = async(Dispatchers.IO) { app.warmUp() }
        assertTrue(youtube.js.preparationStarted.await(5, TimeUnit.SECONDS))
        val opening = async(Dispatchers.IO) { app.streams("abcdefghijk") }
        while (youtube.count("/youtubei/v1/player") == 0) delay(10)
        delay(100)
        assertFalse(opening.isCompleted)
        youtube.js.preparing.countDown()
        warming.await()
        assertEquals("https://v.example/video?n=scrambled-solved", opening.await().video.single().url)
        assertEquals(1, youtube.count("/tv"))
        assertEquals(1, youtube.downloads())
        assertEquals(1, youtube.js.preparations)
        assertEquals(1, youtube.js.engines)
    }

    @Test
    fun `nothing is warmed up when signed out`() = runBlocking {
        youtube.signedIn = false
        youtube.app().warmUp()
        youtube.app().checkPlayer()
        assertTrue(youtube.asked.isEmpty())
        assertEquals(0, youtube.js.engines)
    }

    @Test
    fun `the periodic check prepares a new player, and leaves a prepared one alone`() = runBlocking {
        youtube.app().warmUp()
        val restarted = youtube.app()
        restarted.checkPlayer()
        assertEquals(1, youtube.js.engines)
        youtube.player = "two"
        restarted.checkPlayer()
        assertEquals(2, youtube.js.preparations)
        assertEquals(3, youtube.count("/tv"))
        restarted.streams("abcdefghijk")
        assertEquals(2, youtube.downloads())
        assertEquals(2, youtube.js.preparations)
    }

    @Test
    fun `a failed warm-up is quiet, and the video tries again`() = runBlocking {
        youtube.tvFails = true
        val app = youtube.app()
        app.warmUp()
        youtube.tvFails = false
        assertEquals(1, app.streams("abcdefghijk").video.size)
    }
}
