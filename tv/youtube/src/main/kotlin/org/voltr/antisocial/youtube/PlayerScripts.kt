package org.voltr.antisocial.youtube

import org.voltr.antisocial.core.signatureTimestampIn

/**
 * YouTube's player script, 2.5 MB, is read for two things: the timestamp /player is asked
 * with, and the solver the stream addresses are unscrambled with. Both are kept in [cache] per
 * player, so a player it holds isn't downloaded at all, and a new one is downloaded once:
 * what was fetched for the timestamp is held for the solver.
 */
internal class PlayerScripts(private val cache: SolverCache, private val download: (url: String) -> String) {
    @Volatile private var held: Pair<String, String>? = null

    fun timestamp(playerUrl: String): Int {
        cache.timestamp(playerUrl)?.let {
            Timing.log("signatureTimestamp: cached for this player")
            return it
        }
        val source = Timing.timed("player script download") { download(playerUrl) }
        val timestamp = signatureTimestampIn(source)
        held = playerUrl to source
        // Only a saving: without it the next start downloads the script again.
        runCatching { cache.storeTimestamp(playerUrl, timestamp) }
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
}
