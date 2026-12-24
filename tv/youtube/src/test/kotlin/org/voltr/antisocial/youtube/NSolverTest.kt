package org.voltr.antisocial.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import java.io.BufferedReader
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The apps run the solver in j2v8. Here node stands in, with the same scripts. */
internal class NodeRuntime : JsRuntime {
    private val script = File.createTempFile("node-runtime", ".js").also {
        it.deleteOnExit()
        it.writeText(NodeRuntime::class.java.getResource("/node-runtime.js")!!.readText())
    }
    private val process = ProcessBuilder("node", script.path).redirectErrorStream(false).start()
    private val input = process.inputStream.bufferedReader()
    private val output = process.outputStream.bufferedWriter()

    private fun call(message: JsonObject): JsonObject {
        output.write(message.toString() + "\n")
        output.flush()
        val reply = Json.parseToJsonElement(input.readLine()).jsonObject
        reply["error"]?.let { error(it.toString()) }
        return reply
    }

    override fun execute(script: String): String? =
        call(buildJsonObject { put("op", "run"); put("script", script) })["value"]?.let { (it as? JsonPrimitive)?.contentOrNull }

    override fun setGlobal(name: String, value: String) {
        call(buildJsonObject { put("op", "set"); put("name", name); put("value", value) })
    }

    override fun takeGlobal(name: String): String? =
        call(buildJsonObject { put("op", "take"); put("name", name) })["value"]?.let { (it as? JsonPrimitive)?.contentOrNull }

    override fun clearGlobal(name: String) {
        call(buildJsonObject { put("op", "clear"); put("name", name) })
    }

    override fun close() {
        process.destroy()
    }
}

private fun nodeAvailable() = try {
    ProcessBuilder("node", "--version").start().waitFor() == 0
} catch (e: Exception) {
    false
}

/** Today's (2026-12-19) TV player, tv-player-es6 32ecd6ef, saved in test resources (0.8 MB gzipped). */
private val PLAYER by lazy {
    GZIPInputStream(NSolverTest::class.java.getResourceAsStream("/tv-player-es6-32ecd6ef.js.gz")!!)
        .bufferedReader().use(BufferedReader::readText)
}

private const val PLAYER_URL = "https://www.youtube.com/s/player/32ecd6ef/tv-player-es6.vflset/tv-player-es6.js"

class NSolverTest {
    private fun solver(dir: File, fetches: MutableList<String>, factory: JsRuntimeFactory = JsRuntimeFactory { NodeRuntime() }) =
        NSolver(factory, SolverCache(dir), { url -> fetches += url; PLAYER })

    @Test
    fun `an n value is unscrambled with the tv player`() {
        assumeTrue("needs node", nodeAvailable())
        val dir = Files.createTempDirectory("nsolver").toFile()
        val fetches = mutableListOf<String>()
        val solver = solver(dir, fetches)
        try {
            val answers = solver.solve(PLAYER_URL, listOf("5cNpZqIJ7ixNqU68Y7S", "abcdefghijklmnopqrs")).n
            assertEquals("9O4YqcETu1WXuhuuv", answers["5cNpZqIJ7ixNqU68Y7S"])
            assertTrue(answers.getValue("abcdefghijklmnopqrs").isNotEmpty())
            // The player is fetched and parsed once; the next video reuses the loaded engine.
            solver.solve(PLAYER_URL, listOf("5cNpZqIJ7ixNqU68Y7S"))
            assertEquals(listOf(PLAYER_URL), fetches)
        } finally {
            solver.release()
        }
    }

    @Test
    fun `a signature and an n value are solved in one call`() {
        assumeTrue("needs node", nodeAvailable())
        val solver = solver(Files.createTempDirectory("nsolver").toFile(), mutableListOf())
        try {
            val s = (('a'..'z') + ('A'..'Z') + ('0'..'9')).joinToString("").repeat(2).take(106)
            val solved = solver.solve(PLAYER_URL, listOf("5cNpZqIJ7ixNqU68Y7S"), listOf(s))
            assertEquals("9O4YqcETu1WXuhuuv", solved.n["5cNpZqIJ7ixNqU68Y7S"])
            // A signature is the input's characters, reordered and with a few cut off.
            val signature = solved.sig.getValue(s)
            assertTrue(signature != s && signature.length in 80..106 && signature.all { it in s }, signature)
        } finally {
            solver.release()
        }
    }

    @Test
    fun `a restarted app loads the prepared player from disk instead of parsing it again`() {
        assumeTrue("needs node", nodeAvailable())
        val dir = Files.createTempDirectory("nsolver").toFile()
        val first = mutableListOf<String>()
        solver(dir, first).also { it.solve(PLAYER_URL, listOf("5cNpZqIJ7ixNqU68Y7S")); it.release() }
        assertEquals(1, first.size)

        val second = mutableListOf<String>()
        val restarted = solver(dir, second)
        try {
            assertEquals("9O4YqcETu1WXuhuuv", restarted.solve(PLAYER_URL, listOf("5cNpZqIJ7ixNqU68Y7S")).n["5cNpZqIJ7ixNqU68Y7S"])
            assertTrue(second.isEmpty(), "fetched the player again: $second")
        } finally {
            restarted.release()
        }
    }

    @Test
    fun `a player the solver can't read is an error, not a wrong answer`() {
        assumeTrue("needs node", nodeAvailable())
        val dir = Files.createTempDirectory("nsolver").toFile()
        val solver = NSolver(JsRuntimeFactory { NodeRuntime() }, SolverCache(dir), { "var nothing = 1;" })
        try {
            assertFailsWith<SolverError> { solver.solve(PLAYER_URL, listOf("5cNpZqIJ7ixNqU68Y7S")) }
        } finally {
            solver.release()
        }
    }
}

class NSolverThreadTest {
    private val js = FakeJs()
    private fun solver(idleMillis: Long = 60_000) = NSolver(
        js, SolverCache(Files.createTempDirectory("nsolver").toFile()) { "" }, { "player" }, idleMillis,
    )

    @Test
    fun `the engine is made, used and released on one thread`() {
        val solver = solver()
        solver.prepare("one")
        kotlin.concurrent.thread { solver.solve("one", listOf("abc")) }.join()
        solver.release()
        assertEquals(1, js.engines)
        assertEquals(1, js.closed)
        assertEquals(1, js.threads.toSet().size)
        assertEquals("n-solver", js.threads.first().name)
    }

    @Test
    fun `preparing ahead of a video runs at low priority`() {
        val solver = solver()
        solver.prepare("one")
        assertTrue(js.preparingAt < Thread.NORM_PRIORITY)
        solver.solve("two", listOf("abc"))
        assertEquals(Thread.NORM_PRIORITY, js.preparingAt)
        solver.release()
    }

    @Test
    fun `the engine is let go once it has been idle, counted from the last use`() {
        val solver = solver(idleMillis = 1_000)
        solver.solve("one", listOf("abc"))
        Thread.sleep(600)
        solver.solve("one", listOf("abc"))
        Thread.sleep(600)
        assertEquals(0, js.closed)
        Thread.sleep(900)
        assertEquals(1, js.closed)
        solver.solve("one", listOf("abc"))
        assertEquals(2, js.engines)
        solver.release()
    }
}
