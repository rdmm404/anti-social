package org.voltr.antisocial.youtube

import org.voltr.antisocial.core.signatureTimestampIn
import java.io.File

/**
 * YouTube's player script, 2.5 MB, is read for two things: the timestamp /player is asked
 * with, and the solver the stream addresses are unscrambled with. Both are kept on disk per
 * player, so an unchanged player isn't downloaded at all, and a new one is downloaded once:
 * what was fetched for the timestamp is held for the solver.
 */
internal class PlayerScripts(private val dir: File, private val download: (url: String) -> String) {
    private val file get() = File(dir, "timestamp")

    @Volatile private var held: Pair<String, String>? = null

    fun timestamp(playerUrl: String): Int {
        stored(playerUrl)?.let {
            Timing.log("signatureTimestamp: cached for this player")
            return it
        }
        val source = Timing.timed("player script download") { download(playerUrl) }
        val timestamp = signatureTimestampIn(source)
        held = playerUrl to source
        // Only a saving: without it the next start downloads the script again.
        runCatching {
            dir.mkdirs()
            file.writeText("$playerUrl\n$timestamp")
        }
        return timestamp
    }

    /** The script, for the solver to prepare. */
    fun source(playerUrl: String): String {
        held?.takeIf { it.first == playerUrl }?.let { return it.second }
        return download(playerUrl)
    }

    /** Lets go of a held script, once the solver has what it needs. */
    fun drop() {
        held = null
    }

    private fun stored(playerUrl: String): Int? {
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        return if (lines.getOrNull(0) == playerUrl) lines.getOrNull(1)?.toIntOrNull() else null
    }
}
