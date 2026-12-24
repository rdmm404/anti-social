@file:OptIn(ExperimentalCoroutinesApi::class)

package org.voltr.antisocial.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.voltr.antisocial.core.PlaybackReport.Kind.Playback
import org.voltr.antisocial.core.PlaybackReport.Kind.Watchtime

private val TRACKING = Tracking("abcdefghijk", "ei1", "vm1", "of1", 600, "visitor")

class ReportingTest {
    private val time = TestTimeSource()
    private val sent = mutableListOf<PlaybackReport>()
    private val asked get() = sent.map { it.kind to it.positionSeconds }

    private fun TestScope.reporter(
        tracking: Tracking? = TRACKING,
        send: suspend (PlaybackReport) -> Unit = { sent += it },
    ) = PlaybackReporter(send, this, time).apply { opened(tracking) }

    @Test
    fun `nothing goes out before the video plays`() = runTest {
        val reporter = reporter()
        reporter.tick(0.0, false)
        reporter.paused(0.0)
        reporter.ended(0.0)
        reporter.left(0.0)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `playback goes once, before any watchtime`() = runTest {
        val reporter = reporter()
        reporter.playing(0.0)
        reporter.paused(12.0)
        reporter.playing(12.0)
        reporter.playing(30.0)
        reporter.left(40.0)
        reporter.playing(40.0)
        advanceUntilIdle()
        assertEquals(listOf(Playback to 0.0, Watchtime to 12.0, Watchtime to 40.0), asked)
        assertEquals(1, sent.map { it.cpn }.distinct().size)
        assertEquals(16, sent.first().cpn.length)
    }

    @Test
    fun `each viewing has its own cpn`() = runTest {
        reporter().playing(0.0)
        reporter().playing(0.0)
        advanceUntilIdle()
        assertEquals(2, sent.map { it.cpn }.distinct().size)
    }

    @Test
    fun `a reload keeps the viewing and what it reports with`() = runTest {
        val reporter = reporter()
        reporter.playing(0.0)
        reporter.left(50.0)
        reporter.opened(TRACKING.copy(ei = "ei2"))
        reporter.playing(50.0)
        reporter.paused(60.0)
        advanceUntilIdle()
        assertEquals(listOf(Playback to 0.0, Watchtime to 50.0, Watchtime to 60.0), asked)
        assertEquals(listOf("ei1", "ei1", "ei1"), sent.map { it.tracking.ei })
    }

    @Test
    fun `pausing twice or leaving after a pause reports each real event`() = runTest {
        val reporter = reporter()
        reporter.playing(0.0)
        reporter.paused(5.0)
        reporter.paused(5.0)
        // A seek while paused, then leaving: the new spot goes.
        reporter.left(300.0)
        // Closing pauses the player after leaving: not another report.
        reporter.paused(300.0)
        advanceUntilIdle()
        assertEquals(listOf(Playback to 0.0, Watchtime to 5.0, Watchtime to 300.0), asked)
    }

    @Test
    fun `about once a minute while playing`() = runTest {
        val reporter = reporter()
        reporter.playing(0.0)
        time += 59.seconds
        reporter.tick(59.0, true)
        time += 1.seconds
        // Stalled or seeking: not now.
        reporter.tick(60.0, false)
        reporter.tick(60.0, true)
        time += 30.seconds
        reporter.tick(90.0, true)
        time += 30.seconds
        reporter.tick(120.0, true)
        reporter.paused(121.0)
        time += 600.seconds
        reporter.tick(121.0, false)
        advanceUntilIdle()
        assertEquals(listOf(Playback to 0.0, Watchtime to 60.0, Watchtime to 120.0, Watchtime to 121.0), asked)
    }

    @Test
    fun `a resume and a seek report where the playhead is`() = runTest {
        val reporter = reporter()
        reporter.playing(254.0)
        // Back to an earlier spot.
        reporter.paused(127.0)
        reporter.playing(127.0)
        reporter.ended(601.2)
        advanceUntilIdle()
        // Never past the length.
        assertEquals(listOf(Playback to 254.0, Watchtime to 127.0, Watchtime to 600.0), asked)
    }

    @Test
    fun `without tracking values nothing is sent`() = runTest {
        val reporter = reporter(tracking = null)
        reporter.playing(0.0)
        reporter.left(10.0)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a slow report holds up the next one and not the caller`() = runTest {
        val slow = CompletableDeferred<Unit>()
        val reporter = reporter { if (it.kind == Playback) slow.await(); sent += it }
        reporter.playing(0.0)
        reporter.left(10.0)
        advanceUntilIdle()
        assertTrue(sent.isEmpty())
        slow.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(Playback to 0.0, Watchtime to 10.0), asked)
    }

    @Test
    fun `a failed report doesn't stop the next`() = runTest {
        val reporter = reporter { if (it.kind == Playback) error("offline"); sent += it }
        reporter.playing(0.0)
        reporter.paused(10.0)
        advanceUntilIdle()
        assertEquals(listOf(Watchtime to 10.0), asked)
    }
}
