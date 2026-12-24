package org.voltr.antisocial.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class StayReadyTest {
    private class Counting : YouTube {
        override suspend fun report(report: PlaybackReport) = Unit
        var warmUps = 0
        var checks = 0

        override suspend fun warmUp() { warmUps++ }
        override suspend fun checkPlayer() { checks++ }
        override suspend fun search(query: String): List<Video> = error("not asked")
        override suspend fun channel(id: String): ChannelPage = error("not asked")
        override suspend fun streams(videoId: String): Streams = error("not asked")
        override suspend fun comments(videoId: String): List<Comment> = error("not asked")
        override suspend fun playlist(id: String, limit: Int): YouTubePlaylist = error("not asked")
    }

    @Test
    fun `it warms up at once, then checks every half hour until cancelled`() = runTest {
        val youtube = Counting()
        val ready = launch { youtube.stayReady() }
        delay(1)
        assertEquals(1, youtube.warmUps)
        delay(PLAYER_CHECK_MILLIS - 2)
        assertEquals(0, youtube.checks)
        delay(PLAYER_CHECK_MILLIS + 2)
        assertEquals(2, youtube.checks)
        ready.cancel()
        delay(PLAYER_CHECK_MILLIS)
        assertEquals(2, youtube.checks)
        assertEquals(1, youtube.warmUps)
    }
}
