package org.voltr.antisocial.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** What a report to the account's watch history takes from the answer that supplied the streams. */
data class Tracking(
    val videoId: String,
    val ei: String,
    val vm: String,
    val of: String,
    val lengthSeconds: Long,
    /** The visitor the streams were asked for as. */
    val visitorData: String,
)

/** One report: that a viewing started, or where its playhead is. */
data class PlaybackReport(
    val kind: Kind,
    val tracking: Tracking,
    /** The viewing's own random name, the same on all its reports. */
    val cpn: String,
    val positionSeconds: Double,
) {
    enum class Kind { Playback, Watchtime }
}

/**
 * Tells YouTube about one viewing, so it shows in the account's history with where it was left.
 * Whoever owns the player calls this from the player's thread: [playing] and [paused] as it
 * starts and stops, [tick] every half second, [ended] and [left]. `playback` goes once, when
 * the video first really plays, and nothing goes before it: alone it records nothing.
 *
 * It's apart from the check-ins and never gets in their way or the player's: reports are sent
 * in order on [scope], which must outlive the screen, and a failed one is dropped.
 */
class PlaybackReporter(
    private val send: suspend (PlaybackReport) -> Unit,
    private val scope: CoroutineScope,
    private val time: TimeSource = TimeSource.Monotonic,
) {
    private val cpn = String(CharArray(CPN_LENGTH) { CPN_ALPHABET[Random.nextInt(CPN_ALPHABET.length)] })
    private var tracking: Tracking? = null
    private var started = false
    /** Whether it has played since the last pause, end or leave. */
    private var playing = false
    private var reportedAt: TimeMark? = null
    private var last: Job? = null

    /** The streams being played. Once `playback` is out, a reload doesn't change what's reported. */
    fun opened(tracking: Tracking?) {
        if (!started) this.tracking = tracking
    }

    fun playing(positionSeconds: Double) {
        if (tracking == null) return
        playing = true
        if (!started) {
            started = true
            reportedAt = time.markNow()
            report(PlaybackReport.Kind.Playback, positionSeconds)
        }
    }

    fun tick(positionSeconds: Double, isPlaying: Boolean) {
        val since = reportedAt ?: return
        if (playing && isPlaying && since.elapsedNow() >= EVERY) watchtime(positionSeconds)
    }

    fun paused(positionSeconds: Double) {
        if (!playing) return
        playing = false
        watchtime(positionSeconds)
    }

    fun ended(positionSeconds: Double) {
        if (!started) return
        playing = false
        watchtime(positionSeconds)
    }

    /** The player is going away. Also after a pause, since there may have been a seek. */
    fun left(positionSeconds: Double) = ended(positionSeconds)

    private fun watchtime(positionSeconds: Double) {
        reportedAt = time.markNow()
        report(PlaybackReport.Kind.Watchtime, positionSeconds)
    }

    private fun report(kind: PlaybackReport.Kind, positionSeconds: Double) {
        val tracking = tracking ?: return
        val report = PlaybackReport(kind, tracking, cpn, positionSeconds.coerceIn(0.0, tracking.lengthSeconds.toDouble()))
        val previous = last
        last = scope.launch {
            previous?.join()
            try {
                send(report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // The sender logs its own failures. Nothing here may reach the player.
            }
        }
    }

    private companion object {
        val EVERY = 60.seconds
        const val CPN_LENGTH = 16
        const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    }
}
