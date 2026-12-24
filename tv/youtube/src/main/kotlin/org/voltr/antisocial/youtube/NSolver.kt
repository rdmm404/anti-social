package org.voltr.antisocial.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Level
import java.util.logging.Logger

/*
 * Unscrambles the `n` parameter and the signature of stream URLs with yt-dlp's EJS solver (the scripts in
 * resources/nsigsolver/), the way SmartTube does it. Derived from MediaServiceCore's
 * app/nsigsolver/impl/V8ChallengeProvider.kt and runtime/JsRuntimeChalBaseJCP.kt: the solver
 * parses YouTube's player script into a preprocessed one (once per player, kept on disk), and
 * the runtime that holds it answers each video's challenges. Resync from MediaServiceCore or
 * yt-dlp/ejs when YouTube changes the player.
 *
 * Copyright (c) 2020-present yuliskov. MIT License:
 * https://github.com/yuliskov/MediaServiceCore/blob/master/LICENSE
 */

private val LOG: Logger = Logger.getLogger("NewPipeYouTube")

/** A JavaScript engine. The apps give it one (Android: j2v8), so this module stays plain JVM. */
interface JsRuntime : AutoCloseable {
    /** Runs [script] and returns its value as text. */
    fun execute(script: String): String?

    /** Puts [value] in a global, outside any script, so a few MB of player needn't be quoted. */
    fun setGlobal(name: String, value: String)

    /** Reads a global's text, and removes it. */
    fun takeGlobal(name: String): String?

    fun clearGlobal(name: String)
}

fun interface JsRuntimeFactory {
    fun create(): JsRuntime
}

/** How many players are kept: YouTube goes back and forth between a few at a time. */
private const val KEPT_PLAYERS = 3

/**
 * What's kept on disk of the last few players used, so a player is parsed once, not per start
 * or each time YouTube switches back to it: its preprocessed script and its timestamp, in
 * files named for its address. The least recently used makes room for a new one.
 *
 * A prepared script is only as good as the [solverScripts] that made it, so its name carries
 * their hash, and an app with other scripts prepares the player again.
 */
class SolverCache(private val dir: File, solverScripts: () -> String = ::builtinScripts) {
    /** What the engine runs to prepare a player and to load a prepared one. */
    val scripts: String by lazy(solverScripts)

    /** The name's ending for a player these [scripts] prepared. */
    private val prepared by lazy { "${hash(scripts)}.js" }

    /** The kept players, the most recently used first. */
    private val recent = File(dir, "recent")

    @Synchronized
    fun load(playerUrl: String): String? = read(file(key(playerUrl), prepared))

    @Synchronized
    fun has(playerUrl: String): Boolean = file(key(playerUrl), prepared).isFile

    @Synchronized
    fun store(playerUrl: String, preprocessed: String) {
        write(file(key(playerUrl), prepared), preprocessed)
        used(playerUrl)
    }

    /** The timestamp of the player at [playerUrl], and never another's. */
    @Synchronized
    fun timestamp(playerUrl: String): Int? {
        val lines = read(file(key(playerUrl), "sts"))?.lines() ?: return null
        return if (lines.getOrNull(0) == playerUrl) lines.getOrNull(1)?.toIntOrNull() else null
    }

    @Synchronized
    fun storeTimestamp(playerUrl: String, timestamp: Int) {
        write(file(key(playerUrl), "sts"), "$playerUrl\n$timestamp")
        used(playerUrl)
    }

    /** Forgets a script that doesn't work. Its timestamp, read from YouTube's own, stays. */
    @Synchronized
    fun drop(playerUrl: String) {
        file(key(playerUrl), prepared).delete()
    }

    /** Notes that the player at [playerUrl] is the one in use, and lets go of any past the few kept. */
    @Synchronized
    fun used(playerUrl: String) {
        val key = key(playerUrl)
        // Other scripts' work, and what an older app kept its one timestamp in.
        dir.listFiles { f -> f.name.startsWith("player-") && f.name.endsWith(".js") && !f.name.endsWith(prepared) }
            ?.forEach { it.delete() }
        File(dir, "timestamp").delete()
        val files = dir.listFiles { f -> f.name.startsWith("player-") }.orEmpty()
        val present = files.map { it.name.removePrefix("player-").substringBefore('.') }.toSet()
        // A file the list doesn't name, such as an older app's, counts as used longest ago.
        val order = (listOf(key) + read(recent)?.lines().orEmpty().filter { it in present } + present).distinct()
        order.drop(KEPT_PLAYERS).forEach { old ->
            file(old, prepared).delete()
            file(old, "sts").delete()
        }
        // Only for choosing what to evict: losing it costs a preparation at worst.
        runCatching { write(recent, order.take(KEPT_PLAYERS).joinToString("\n")) }
    }

    private fun file(key: String, kind: String) = File(dir, "player-$key.$kind")

    private fun read(file: File): String? = runCatching { file.readText() }.getOrNull()

    /** All or nothing, so an app killed midway doesn't leave half a player behind. */
    private fun write(file: File, text: String) {
        dir.mkdirs()
        val partial = File(dir, "writing")
        partial.writeText(text)
        if (!partial.renameTo(file)) throw IOException("Can't write ${file.name}")
    }

    private fun key(playerUrl: String) = hash(playerUrl)

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)
}

/** The solver could not answer. [message] says why, for the log. */
class SolverError(message: String, cause: Throwable? = null) : Exception(message, cause)

private const val SOURCE_GLOBAL = "webPlayerSource"
private const val PREPROCESSED_GLOBAL = "webPreprocessedPlayer"
private const val RELEASE_IDLE_MILLIS = 10 * 60 * 1000L
/** Android's background priority: the screens go first on the TV's slow CPU. */
private const val BACKGROUND_PRIORITY = 4

/** Answers each request from the solvers loaded from the preprocessed player. */
private const val SOLVE_FUNCTION_SCRIPT = """
    var webSolveLoaded = function (requests) {
        var solvers = { n: null, sig: null };
        webSolverFactory(solvers);
        var responses = requests.map(function (request) {
            if (request.type !== 'n' && request.type !== 'sig') {
                return { type: 'error', error: 'Unknown request type: ' + request.type };
            }
            var solver = solvers[request.type];
            if (!solver) {
                return { type: 'error', error: 'Failed to extract ' + request.type + ' function' };
            }
            try {
                var data = {};
                for (var i = 0; i < request.challenges.length; i++) {
                    data[request.challenges[i]] = solver(request.challenges[i]);
                }
                return { type: 'result', data: data };
            } catch (error) {
                return { type: 'error', error: error instanceof Error ? error.message + '\n' + error.stack : '' + error };
            }
        });
        return { type: 'result', responses: responses };
    };
    "";
"""

/** The answer for each challenge asked about, by kind. */
class Solved(val n: Map<String, String>, val sig: Map<String, String>)

/**
 * Solves `n` and signature challenges against a player script. The runtime keeps the player's solvers loaded
 * between videos, and lets go of them after ten idle minutes. [fetchPlayer] downloads the script.
 *
 * The engine is made, used and released on one thread of its own, as j2v8 wants. Work queues
 * there, so a video asked for while its player is being prepared waits for that preparation.
 */
class NSolver(
    private val runtimes: JsRuntimeFactory,
    private val cache: SolverCache,
    private val fetchPlayer: (playerUrl: String) -> String,
    private val idleMillis: Long = RELEASE_IDLE_MILLIS,
) {
    @Volatile private var worker: Thread? = null
    private val thread = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "n-solver").also {
            it.isDaemon = true
            it.priority = Thread.NORM_PRIORITY
            worker = it
        }
    }.apply { removeOnCancelPolicy = true }

    /** How many videos are waiting for an answer. */
    private val waiting = AtomicInteger()

    // All of these are the solver thread's own.
    private var runtime: JsRuntime? = null
    private var loadedPlayer: String? = null
    private var idle: ScheduledFuture<*>? = null
    /** Whether the call under way parsed the player itself. */
    private var parsedNow = false

    /**
     * The answers for the `n` values and the signatures of one video, both from the player at
     * [playerUrl], in one call of the engine.
     */
    fun solve(playerUrl: String, n: List<String>, sig: List<String> = emptyList()): Solved {
        val asks = listOf("n" to n, "sig" to sig).filter { it.second.isNotEmpty() }
        if (asks.isEmpty()) return Solved(emptyMap(), emptyMap())
        val count = n.size + sig.size
        val asked = System.nanoTime()
        waiting.incrementAndGet()
        // Whatever is being prepared now has someone waiting for it.
        worker?.priority = Thread.NORM_PRIORITY
        return try {
            onSolverThread {
                Timing.log("n solve: waited ${(System.nanoTime() - asked) / 1_000_000} ms for the solver, $count challenges")
                withPlayer(playerUrl) {
                    val request = buildJsonArray {
                        for ((type, challenges) in asks) add(buildJsonObject {
                            put("type", type)
                            put("challenges", JsonArray(challenges.map(::JsonPrimitive)))
                        })
                    }
                    val output = Timing.timed("n solve: run webSolveLoaded for $count challenges") {
                        parse(run("JSON.stringify(webSolveLoaded($request));"))
                    }
                    // Read while the player is still at hand: a wrong answer is its failure too.
                    val answers = asks.withIndex().associate { (i, ask) -> ask.first to answers(output, i, ask.first, ask.second) }
                    Solved(answers["n"].orEmpty(), answers["sig"].orEmpty())
                }
            }
        } finally {
            waiting.decrementAndGet()
        }
    }

    /** The answers in the response at [index], which was asked for [type]. */
    private fun answers(output: JsonObject, index: Int, type: String, challenges: List<String>): Map<String, String> {
        val response = (output["responses"] as? JsonArray)?.getOrNull(index)?.jsonObject
            ?: throw SolverError("The solver gave no $type response")
        if (response.string("type") == "error") throw SolverError("The $type solver: ${response.string("error")}")
        val data = response["data"] as? JsonObject ?: throw SolverError("The $type solver gave no data")
        return challenges.associateWith { data.string(it) ?: throw SolverError("No answer for a $type value") }
    }

    /** Loads the player at [playerUrl] ahead of a video, at low priority. */
    fun prepare(playerUrl: String) = onSolverThread {
        val me = Thread.currentThread()
        me.priority = BACKGROUND_PRIORITY
        // Looked at after lowering, so a video that asked meanwhile isn't left behind.
        if (waiting.get() > 0) me.priority = Thread.NORM_PRIORITY
        try {
            withPlayer(playerUrl) {}
        } finally {
            me.priority = Thread.NORM_PRIORITY
        }
    }

    /** Whether the player at [playerUrl] has been parsed already, which is the slow part. */
    fun isPrepared(playerUrl: String): Boolean = cache.has(playerUrl)

    /** Lets go of the engine now. */
    fun release() = onSolverThread { dispose() }

    private fun <T> onSolverThread(block: () -> T): T = try {
        thread.submit(Callable(block)).get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    /**
     * Runs [block] with the player loaded, then starts the idle time over. A kept player can
     * load and still not work, so when the solver fails with one it's thrown away, and tried
     * once more, parsed afresh.
     */
    private fun <T> withPlayer(playerUrl: String, block: () -> T): T {
        idle?.cancel(false)
        parsedNow = false
        try {
            return try {
                attempt(playerUrl, block)
            } catch (e: SolverError) {
                discard(playerUrl)
                // Parsed just now: parsing it again would only fail again.
                if (parsedNow) throw e
                LOG.warning("The kept player for the n solver failed, so it's parsed again: ${e.message}")
                try {
                    attempt(playerUrl, block)
                } catch (again: SolverError) {
                    discard(playerUrl)
                    throw again
                }
            }
        } catch (e: IOException) {
            // The script couldn't be downloaded, which is no fault of the solver's.
            dispose()
            throw e
        } finally {
            idle = runtime?.let { thread.schedule({ dispose() }, idleMillis, TimeUnit.MILLISECONDS) }
        }
    }

    private fun <T> attempt(playerUrl: String, block: () -> T): T = try {
        loadPlayer(playerUrl)
        // Failing to note it mustn't fail a video.
        runCatching { cache.used(playerUrl) }
        block()
    } catch (e: SolverError) {
        throw e
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        throw SolverError("The n solver failed: ${e.message}", e)
    }

    private fun discard(playerUrl: String) {
        dispose()
        cache.drop(playerUrl)
    }

    private fun loadPlayer(playerUrl: String) {
        if (runtime != null && loadedPlayer == playerUrl) { Timing.log("n solver: player already loaded"); return }
        Timing.log("n solver: loading player (engine ${if (runtime != null) "held, other player" else "absent"})")
        dispose()
        val fresh = Timing.timed("engine create (V8.createV8Runtime)") { runtimes.create() }
        runtime = fresh
        // The libraries and the solver core: parsed once for this engine.
        Timing.timed("run solver libraries (scripts())") { run(cache.scripts) }

        val loadStart = System.currentTimeMillis()
        Timing.timed("cache read from disk", { s: String? -> if (s == null) "miss" else "${s.length} chars" }) { cache.load(playerUrl) }?.let { cached ->
            if (Timing.timed("loadSolvers (cached player)") { loadSolvers(cached) }) {
                LOG.info("Loaded the n solver's player from the cache in ${System.currentTimeMillis() - loadStart} ms")
                loadedPlayer = playerUrl
                return
            }
            LOG.warning("The cached player for the n solver doesn't load; fetching it again")
            cache.drop(playerUrl)
        }

        parsedNow = true
        val started = System.currentTimeMillis()
        val source = Timing.timed("fetch player for solver", { s: String -> "${s.length} chars" }) { fetchPlayer(playerUrl) }
        val preprocessed = Timing.timed("preprocess player", { s: String -> "${s.length} chars" }) { preprocess(source) }
        if (!Timing.timed("loadSolvers (fresh player)") { loadSolvers(preprocessed) }) throw SolverError("The preprocessed player doesn't load")
        LOG.info("Prepared the n solver for a new player in ${System.currentTimeMillis() - started} ms")
        // Only a saving: without it the next start parses the player again.
        runCatching { Timing.timed("cache store to disk") { cache.store(playerUrl, preprocessed) } }
            .onFailure { LOG.warning("Can't keep the prepared player: ${it.message}") }
        loadedPlayer = playerUrl
    }

    /** The source goes in, and the preprocessed player comes out, as globals, not in a script's text. */
    private fun preprocess(source: String): String {
        val rt = runtime ?: throw SolverError("No JS engine")
        rt.setGlobal(SOURCE_GLOBAL, source)
        try {
            parse(rt.execute("""
                var $PREPROCESSED_GLOBAL;
                (function () {
                    var output = jsc({ type: "player", player: $SOURCE_GLOBAL, requests: [], output_preprocessed: true });
                    $PREPROCESSED_GLOBAL = output.preprocessed_player;
                    delete output.preprocessed_player;
                    return JSON.stringify(output);
                })();
            """) ?: throw SolverError("The solver gave no output"))
        } finally {
            rt.clearGlobal(SOURCE_GLOBAL)
        }
        return rt.takeGlobal(PREPROCESSED_GLOBAL) ?: throw SolverError("The solver gave no preprocessed player")
    }

    private fun loadSolvers(preprocessed: String): Boolean {
        val rt = runtime ?: return false
        rt.setGlobal(PREPROCESSED_GLOBAL, preprocessed)
        return try {
            rt.execute("var webSolverFactory = new Function('_result', $PREPROCESSED_GLOBAL);\n$SOLVE_FUNCTION_SCRIPT")
            true
        } catch (e: Exception) {
            LOG.log(Level.WARNING, "Can't load the n solver's player: ${e.message}")
            false
        } finally {
            rt.clearGlobal(PREPROCESSED_GLOBAL)
        }
    }

    private fun run(script: String): String =
        (runtime ?: throw SolverError("No JS engine")).execute(script) ?: throw SolverError("The JS engine gave no answer")

    private fun parse(text: String): JsonObject {
        val json = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            throw SolverError("Can't read the solver's output", e)
        }
        if (json.string("type") == "error") throw SolverError("The solver: ${json.string("error")}")
        return json
    }

    private fun dispose() {
        loadedPlayer = null
        val rt = runtime ?: return
        runtime = null
        try {
            Timing.timed("engine release (close)") { rt.close() }
        } catch (e: Exception) {
            LOG.warning("Can't let go of the JS engine: ${e.message}")
        }
    }

    private fun JsonObject.string(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull
}

/** polyfill, meriyah, astring and the solver core, in the order they need to load. */
fun builtinScripts(): String =
    listOf("polyfill.js", "meriyah-6.1.4.min.js", "astring-1.9.0.min.js", "yt.solver.core.js").joinToString("\n") { name ->
        NSolver::class.java.getResourceAsStream("/nsigsolver/$name")?.bufferedReader()?.use { it.readText() }
            ?: throw SolverError("Missing $name")
    } + "\n\"\";"
