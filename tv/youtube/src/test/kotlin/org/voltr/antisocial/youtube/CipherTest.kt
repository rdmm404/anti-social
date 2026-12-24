package org.voltr.antisocial.youtube

import kotlinx.coroutines.runBlocking
import org.voltr.antisocial.core.YouTubeError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Videos whose addresses come as `signatureCipher`, from the request to the addresses played. */
class CipherTest {
    private val youtube = FakeYouTube()

    private fun open() = runBlocking { youtube.app().streams("abcdefghijk") }

    @Test
    fun `a ciphered answer plays, its n and signature solved in one call`() {
        youtube.cipheredMixed = false
        val streams = open()
        assertEquals("https://v.example/video?n=scrambled-solved&sig=SIG%3Dvideo-solved", streams.video.single().url)
        assertEquals("https://v.example/audio?n=scrambled-solved&sig=SIG%3Daudio-solved", streams.audio.url)
        assertEquals(1, youtube.js.requests)
        assertEquals(listOf("n", "sig"), youtube.js.solves)
    }

    @Test
    fun `plain and ciphered addresses mix`() {
        youtube.cipheredMixed = true
        val streams = open()
        assertEquals("https://v.example/video?n=scrambled-solved", streams.video.single().url)
        assertEquals("https://v.example/audio?n=scrambled-solved&sig=SIG%3Daudio-solved", streams.audio.url)
    }

    @Test
    fun `a signature the solver can't solve is a clear error`() {
        youtube.cipheredMixed = false
        youtube.js.signatureFails = true
        val error = assertFailsWith<YouTubeError> { open() }
        assertEquals("Couldn't unscramble YouTube's stream addresses.", error.message)
    }
}
