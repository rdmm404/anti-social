package org.voltr.antisocial.youtube

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.voltr.antisocial.core.LoginStore
import org.voltr.antisocial.core.PlaybackReport
import org.voltr.antisocial.core.TV_PAGE_USER_AGENT
import org.voltr.antisocial.core.Tokens
import org.voltr.antisocial.core.Tracking
import org.voltr.antisocial.core.YouTubeLogin
import org.voltr.antisocial.core.YouTubeSession
import java.io.IOException
import java.net.ServerSocket
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val TRACKING = Tracking("abcdefghijk", "e+i=", "vm_1", "of-1", 600, "visitor==")

private fun report(kind: PlaybackReport.Kind, at: Double) = PlaybackReport(kind, TRACKING, "0123456789abcdef", at)

private fun session() = YouTubeSession(object : LoginStore {
    override fun load() = YouTubeLogin("id", "secret", Tokens("SECRET-TOKEN", "refresh", Long.MAX_VALUE))
    override fun save(login: YouTubeLogin) = Unit
    override fun clear() = Unit
})

private fun answering(seen: MutableList<Request>, answer: () -> Int) = OkHttpClient.Builder().addInterceptor { chain ->
    seen += chain.request()
    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(answer()).message("")
        .body("".toResponseBody()).build()
}.build()

private fun logged(block: () -> Unit): List<String> {
    val lines = mutableListOf<String>()
    val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            lines += record.message + (record.thrown?.toString() ?: "")
        }
        override fun flush() = Unit
        override fun close() = Unit
    }
    val logger = Logger.getLogger("NewPipeYouTube")
    logger.addHandler(handler)
    try {
        block()
    } finally {
        logger.removeHandler(handler)
    }
    return lines
}

class ReportUrlTest {
    private fun parameters(report: PlaybackReport) =
        reportUrl(report).let { url -> url.queryParameterNames.associateWith { url.queryParameter(it) } }

    private val shared = mapOf(
        "ns" to "yt", "ver" to "2", "docid" to "abcdefghijk", "cpn" to "0123456789abcdef",
        "ei" to "e+i=", "vm" to "vm_1", "of" to "of-1", "len" to "600",
    )

    @Test
    fun playback() {
        val report = report(PlaybackReport.Kind.Playback, 0.0)
        assertEquals("https://www.youtube.com/api/stats/playback", reportUrl(report).toString().substringBefore('?'))
        assertEquals(shared + ("cmt" to "0.000"), parameters(report))
    }

    @Test
    fun watchtime() {
        val report = report(PlaybackReport.Kind.Watchtime, 254.5)
        assertEquals("https://www.youtube.com/api/stats/watchtime", reportUrl(report).toString().substringBefore('?'))
        assertEquals(
            shared + mapOf("cmt" to "254.500", "st" to "0", "et" to "254.500", "final" to "1"),
            parameters(report),
        )
    }
}

class ReportSendTest {
    @Test
    fun `it's sent signed in, as the spike sent it`() {
        val seen = mutableListOf<Request>()
        runBlocking { ReportRequests(session(), answering(seen) { 204 }).send(report(PlaybackReport.Kind.Playback, 0.0)) }
        val request = seen.single()
        assertEquals("GET", request.method)
        assertEquals("Bearer SECRET-TOKEN", request.header("Authorization"))
        assertEquals(TV_PAGE_USER_AGENT, request.header("User-Agent"))
        assertEquals("visitor==", request.header("X-Goog-Visitor-Id"))
        assertEquals("https://www.youtube.com/tv", request.header("Referer"))
    }

    @Test
    fun `a refusal or a network failure is logged without the token or the address`() {
        val refusing = answering(mutableListOf()) { 500 }
        val offline = answering(mutableListOf()) { throw IOException("failed https://www.youtube.com/api?ei=SECRET") }
        val lines = logged {
            runBlocking {
                ReportRequests(session(), refusing).send(report(PlaybackReport.Kind.Playback, 0.0))
                ReportRequests(session(), offline).send(report(PlaybackReport.Kind.Watchtime, 9.0))
            }
        }
        assertEquals(2, lines.size, lines.toString())
        assertTrue(lines.none { "SECRET" in it || "http://" in it || "https://" in it || "ei=" in it }, lines.toString())
    }

    @Test
    fun `a report that gets no answer is given up on`() {
        // Accepts the connection and never answers.
        ServerSocket(0).use { server ->
            val local = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url("http://127.0.0.1:${server.localPort}/").build())
            }.build()
            val started = System.nanoTime()
            runBlocking { ReportRequests(session(), local, timeoutMillis = 300).send(report(PlaybackReport.Kind.Playback, 0.0)) }
            assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
        }
    }
}

class TrackingTest {
    private fun answer(tracking: String) = parsePlayer(
        Json.parseToJsonElement("""{"playabilityStatus": {"status": "OK"} $tracking}""").jsonObject,
    ).tracking

    private fun url(query: String) =
        ""","playbackTracking": {"videostatsWatchtimeUrl": {"baseUrl": "https://s.youtube.com/api/stats/watchtime?$query"}}"""

    @Test
    fun `ei, vm and of come from the watch-time address`() {
        assertEquals(TrackingParameters("a b=", "v", "o"), answer(url("cl=1&ei=a%20b%3D&vm=v&of=o&len=60")))
    }

    @Test
    fun `missing values mean no tracking`() {
        assertNull(answer(""))
        assertNull(answer(""","playbackTracking": {}"""))
        assertNull(answer(url("ei=e&vm=v")))
        assertNull(answer(""","playbackTracking": {"videostatsWatchtimeUrl": {"baseUrl": "not an address"}}"""))
    }

    @Test
    fun `streams carry them, and play without them`() = runBlocking {
        val youTube = FakeYouTube()
        assertNull(youTube.app().streams("abcdefghijk").tracking)
        youTube.tracked = true
        assertEquals(
            Tracking("abcdefghijk", "e", "v", "o", 61, "v"),
            youTube.app().streams("abcdefghijk").tracking,
        )
    }
}
