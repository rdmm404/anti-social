package org.voltr.antisocial.youtube

import kotlinx.coroutines.runBlocking
import org.voltr.antisocial.core.YouTubeError
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun url(player: String) = "https://www.youtube.com/s/player/$player/tv.js"

private fun key(player: String) = MessageDigest.getInstance("SHA-256").digest(url(player).toByteArray())
    .joinToString("") { "%02x".format(it) }.take(16)

class PlayerCacheTest {
    private val youtube = FakeYouTube()

    /** A video opened after a restart, with YouTube serving [player]. */
    private fun open(player: String) = runBlocking {
        youtube.player = player
        youtube.app().streams("abcdefghijk")
        assertPaired(player)
    }

    /** /player was asked with the timestamp of the player that then unscrambled the addresses. */
    private fun assertPaired(player: String) {
        assertEquals(youtube.timestampOf(player), youtube.timestamps.last())
        assertEquals(fakeScript(youtube.timestampOf(player)), youtube.js.answered.last())
    }

    private fun kept() = youtube.dir.list()!!.filter { it.endsWith(".js") }.map { it.substringBefore('.') }.toSet()

    private fun files(vararg players: String) = players.map { "player-${key(it)}" }.toSet()

    private fun script(player: String) =
        youtube.dir.listFiles()!!.single { it.name.startsWith("player-${key(player)}.") && it.name.endsWith(".js") }

    @Test
    fun `going back to a player doesn't prepare or download it again`() {
        open("a")
        open("b")
        open("a")
        open("b")
        assertEquals(2, youtube.js.preparations)
        assertEquals(2, youtube.downloads())
    }

    @Test
    fun `a fourth player evicts the least recently used, not the oldest written`() {
        open("a")
        open("b")
        open("c")
        open("a")
        open("d")
        assertEquals(files("a", "c", "d"), kept())
        assertFalse(File(youtube.dir, "player-${key("b")}.sts").exists())
        open("a")
        open("c")
        assertEquals(4, youtube.js.preparations)
        open("b")
        assertEquals(5, youtube.js.preparations)
        assertEquals(5, youtube.downloads())
    }

    @Test
    fun `a player the engine already holds still counts as used`() {
        val cache = SolverCache(youtube.dir) { "" }
        val solver = NSolver(youtube.js, cache, { "player" })
        solver.solve(url("a"), listOf("n"))
        cache.storeTimestamp(url("b"), 2)
        cache.storeTimestamp(url("c"), 3)
        // Answered from the engine, without reading the disk.
        solver.solve(url("a"), listOf("n"))
        cache.storeTimestamp(url("d"), 4)
        assertEquals(files("a"), kept())
        assertNull(cache.timestamp(url("b")))
        solver.release()
    }

    @Test
    fun `a player that won't load is dropped alone`() {
        open("a")
        open("b")
        script("a").writeText("half a play")
        open("a")
        assertEquals(3, youtube.js.preparations)
        assertEquals(3, youtube.downloads())
        open("b")
        assertEquals(3, youtube.js.preparations)
        assertEquals(3, youtube.downloads())
    }

    @Test
    fun `a timestamp is only ever its own player's`() {
        val cache = SolverCache(youtube.dir)
        cache.storeTimestamp(url("a"), 1)
        cache.storeTimestamp(url("b"), 2)
        assertEquals(1, cache.timestamp(url("a")))
        assertEquals(2, cache.timestamp(url("b")))
        File(youtube.dir, "player-${key("a")}.sts").writeText("${url("b")}\n2")
        assertNull(cache.timestamp(url("a")))
    }

    @Test
    fun `a player changing while a video opens doesn't split the pair`() = runBlocking {
        youtube.player = "a"
        val app = youtube.app()
        youtube.duringPlayer = {
            youtube.player = "b"
            runBlocking { app.checkPlayer() }
        }
        app.streams("abcdefghijk")
        assertPaired("a")
        app.streams("abcdefghijk")
        assertPaired("b")
    }

    @Test
    fun `an older app's single player is cleared away and prepared again`() {
        youtube.dir.mkdirs()
        // As the app before kept it: a script that doesn't say which solver made it.
        File(youtube.dir, "player-${key("a")}.js").writeText("prepared by who knows")
        File(youtube.dir, "timestamp").writeText("${url("a")}\n1")
        open("a")
        assertEquals(1, youtube.js.preparations)
        assertFalse(File(youtube.dir, "timestamp").exists())
        assertFalse(File(youtube.dir, "player-${key("a")}.js").exists())
        assertEquals(files("a"), kept())
    }

    @Test
    fun `other solver scripts don't reuse a prepared player, but keep its timestamp`() {
        val old = SolverCache(youtube.dir) { "one solver" }
        old.storeTimestamp(url("a"), 1)
        old.store(url("a"), "prepared by one solver")
        val same = SolverCache(youtube.dir) { "one solver" }
        assertEquals("prepared by one solver", same.load(url("a")))
        val new = SolverCache(youtube.dir) { "another solver" }
        assertFalse(new.has(url("a")))
        assertNull(new.load(url("a")))
        assertEquals(1, new.timestamp(url("a")))
        new.store(url("a"), "prepared by another")
        assertNull(old.load(url("a")))
        assertEquals(1, youtube.dir.list()!!.count { it.endsWith(".js") })
    }
}

class SolverFailureTest {
    private val youtube = FakeYouTube()

    private fun open() = runBlocking { youtube.app().streams("abcdefghijk") }

    private fun kept() = youtube.dir.listFiles()!!.filter { it.name.endsWith(".js") }

    @Test
    fun `a kept player that loads but doesn't work is parsed again, once`() {
        open()
        val good = kept().single().readText()
        kept().single().writeText("prepared wrongly")
        youtube.js.broken = { it == "wrongly" }
        assertEquals("https://v.example/video?n=scrambled-solved", open().video.single().url)
        assertEquals(2, youtube.js.preparations)
        assertEquals(good, kept().single().readText())
    }

    @Test
    fun `when parsing again doesn't help there's one error, and nothing bad is kept`() {
        open()
        youtube.js.broken = { true }
        val error = assertFailsWith<YouTubeError> { open() }
        assertEquals("Couldn't unscramble YouTube's stream addresses.", error.message)
        assertEquals(2, youtube.js.preparations)
        assertTrue(kept().isEmpty())
    }

    @Test
    fun `a player parsed just now isn't parsed a second time`() {
        youtube.js.broken = { true }
        assertFailsWith<YouTubeError> { open() }
        assertEquals(1, youtube.js.preparations)
        assertTrue(kept().isEmpty())
    }

    @Test
    fun `a failed download is a network error, and isn't retried`() {
        open()
        kept().single().delete()
        youtube.scriptFails = true
        val error = assertFailsWith<YouTubeError> { open() }
        assertEquals("Can't reach YouTube (IOException).", error.message)
        assertEquals(2, youtube.downloads())
    }

    @Test
    fun `a new player's script is let go when the video can't be played`() = runBlocking {
        val app = youtube.app()
        youtube.unplayable = true
        assertFailsWith<YouTubeError> { app.streams("abcdefghijk") }
        youtube.unplayable = false
        app.streams("abcdefghijk")
        // Downloaded again for the solver, since it wasn't still being held.
        assertEquals(2, youtube.downloads())
    }
}
