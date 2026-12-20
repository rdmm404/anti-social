package org.voltr.antisocial.youtube

import java.util.logging.Logger

/** Measurement only: one log line per step of opening a video, under the tag AntiSocialTiming. */
object Timing {
    private val LOG: Logger = Logger.getLogger("AntiSocialTiming")

    fun log(message: String) = LOG.info(message)

    suspend inline fun <T> timedSuspend(label: String, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return block()
        } finally {
            log("$label: ${(System.nanoTime() - start) / 1_000_000} ms")
        }
    }

    /** Runs [block] and logs how long it took, plus [detail] of its result when given. */
    inline fun <T> timed(label: String, detail: (T) -> String = { "" }, block: () -> T): T {
        val start = System.nanoTime()
        var result: T? = null
        try {
            result = block()
            return result
        } finally {
            val ms = (System.nanoTime() - start) / 1_000_000
            val extra = result?.let { detail(it) }.orEmpty()
            log("$label: $ms ms${if (extra.isEmpty()) "" else " ($extra)"}")
        }
    }
}
