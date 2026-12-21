package org.voltr.antisocial.youtube

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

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
