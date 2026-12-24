package org.voltr.antisocial.youtube

import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.voltr.antisocial.core.PlaybackReport
import org.voltr.antisocial.core.TV_PAGE_USER_AGENT
import org.voltr.antisocial.core.YouTubeSession
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

/*
 * The addresses are built as SmartTube builds them (MediaServiceCore, MIT, copyright (c)
 * 2020-present yuliskov): on www.youtube.com, taking only `ei`, `vm` and `of` from /player.
 */

private val LOG: Logger = Logger.getLogger("NewPipeYouTube")

internal fun reportUrl(report: PlaybackReport): HttpUrl {
    val tracking = report.tracking
    val watchtime = report.kind == PlaybackReport.Kind.Watchtime
    val position = String.format(Locale.US, "%.3f", report.positionSeconds)
    return "https://www.youtube.com/api/stats/${if (watchtime) "watchtime" else "playback"}".toHttpUrl().newBuilder()
        .addQueryParameter("ns", "yt")
        .addQueryParameter("ver", "2")
        .addQueryParameter("docid", tracking.videoId)
        .addQueryParameter("cpn", report.cpn)
        .addQueryParameter("ei", tracking.ei)
        .addQueryParameter("vm", tracking.vm)
        .addQueryParameter("of", tracking.of)
        .addQueryParameter("len", tracking.lengthSeconds.toString())
        .addQueryParameter("cmt", position)
        .apply {
            if (watchtime) {
                addQueryParameter("st", "0")
                addQueryParameter("et", position)
                addQueryParameter("final", "1")
            }
        }
        .build()
}

/**
 * Sends a report, signed in. A failure is logged and dropped: nothing waits for a report, and
 * neither the token nor the address goes to a log. YouTube answers 204 whether or not it
 * records anything, so an answer isn't proof that it did.
 */
internal class ReportRequests(
    private val session: YouTubeSession,
    http: OkHttpClient,
    timeoutMillis: Long = TIMEOUT_MILLIS,
) {
    private val http = http.newBuilder().callTimeout(timeoutMillis, TimeUnit.MILLISECONDS).build()

    suspend fun send(report: PlaybackReport) {
        val name = "${report.kind.name.lowercase()} of ${report.tracking.videoId} at ${report.positionSeconds.toLong()} s"
        try {
            var code = get(report, session.accessToken())
            if (code == 401) code = get(report, session.renewNow())
            if (code in 200..299) LOG.info("Sent $name: HTTP $code")
            else LOG.warning("Couldn't report $name: HTTP $code")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The class only: a message can carry the address.
            LOG.log(Level.WARNING, "Couldn't report $name: ${e.javaClass.simpleName}")
        }
    }

    private fun get(report: PlaybackReport, token: String): Int {
        val request = Request.Builder()
            .url(reportUrl(report))
            .header("Authorization", "Bearer $token")
            .header("User-Agent", TV_PAGE_USER_AGENT)
            .header("X-Goog-Visitor-Id", report.tracking.visitorData)
            .header("Referer", "https://www.youtube.com/tv")
            .build()
        return http.newCall(request).execute().use { it.code }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
