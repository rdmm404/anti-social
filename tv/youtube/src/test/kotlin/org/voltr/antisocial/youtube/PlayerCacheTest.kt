package org.voltr.antisocial.youtube

import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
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

    private fun kept() = youtube.dir.list()!!.filter { it.endsWith(".js") }.toSet()

    private fun files(vararg players: String) = players.map { "player-${key(it)}.js" }.toSet()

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
        val cache = SolverCache(youtube.dir)
        val solver = NSolver(youtube.js, cache, { "player" }, { "" })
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
        File(youtube.dir, "player-${key("a")}.js").writeText("half a play")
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
    fun `an older app's single player is taken over`() {
        open("a")
        // As the app before kept it: the script named the same, the timestamp in one file.
        File(youtube.dir, "player-${key("a")}.sts").delete()
        File(youtube.dir, "recent").delete()
        File(youtube.dir, "timestamp").writeText("${url("a")}\n${youtube.timestampOf("a")}")
        open("a")
        assertEquals(1, youtube.js.preparations)
        assertEquals(1, youtube.downloads())
        assertFalse(File(youtube.dir, "timestamp").exists())
        open("b")
        assertEquals(files("a", "b"), kept())
    }

    @Test
    fun `an unreadable leftover from an older app is thrown away`() {
        File(youtube.dir, "timestamp").writeText("nonsense")
        open("a")
        assertFalse(File(youtube.dir, "timestamp").exists())
        assertTrue(files("a") == kept())
    }
}
