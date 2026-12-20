package org.voltr.antisocial.youtube

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.voltr.antisocial.core.YouTubeAuth
import org.voltr.antisocial.core.YouTubeSession
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.jsonObject

/* The request's shape is SmartTube's (MediaServiceCore, MIT, copyright (c) 2020-present yuliskov). */

private const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"

/** What the TV page says, for all clients: who to speak as, and the player script's timestamp. */
internal class TvContext(
    private val auth: YouTubeAuth,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Info(val visitorData: String, val signatureTimestamp: Int, val playerUrl: String = "")

    private val lock = Mutex()
    private var cached: Info? = null
    private var cachedAt = 0L

    suspend fun get(): Info = lock.withLock {
        cached?.takeIf { now() - cachedAt < TTL_MILLIS }?.let { Timing.log("tv info: cached"); return it }
        val page = Timing.timed("tv page fetch") { auth.tvPage() }
        val info = Timing.timed("signatureTimestamp (downloads the player script)") {
            Info(page.visitorData, auth.signatureTimestamp(page), page.playerUrl)
        }
        cached = info
        cachedAt = now()
        info
    }

    /** After a run of failures the page may have moved on. */
    suspend fun forget() = lock.withLock { cached = null }

    private companion object {
        const val TTL_MILLIS = 60 * 60 * 1000L
    }
}

/** The signed-in /player request for one client. The token never goes to a log. */
internal class PlayerRequests(
    private val session: YouTubeSession,
    private val tv: TvContext,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val language: String = "en",
    private val country: String = "US",
) {
    suspend fun fetch(client: PlayerClient, videoId: String): JsonObject {
        val info = Timing.timed("tv.get (total)") { tv.get() }
        val body = body(client, videoId, info).toString().toRequestBody(JSON)
        var token = Timing.timed("access token (refresh only if expired)") { session.accessToken() }
        var renewed = false
        while (true) {
            val started = System.nanoTime()
            val request = Request.Builder()
                .url(PLAYER_URL)
                .post(body)
                .header("Content-Type", "application/json")
                .header("User-Agent", client.userAgent)
                .header("X-YouTube-Client-Name", client.nameId)
                .header("X-YouTube-Client-Version", client.version)
                .header("X-Goog-Visitor-Id", info.visitorData)
                .header("Origin", "https://www.youtube.com")
                .apply { client.referer?.let { header("Referer", it) } }
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(request).execute().use { response ->
                Timing.log("/player ${client.label}: headers in ${(System.nanoTime() - started) / 1_000_000} ms, HTTP ${response.code}")
                if (response.code == 401 && !renewed) {
                    renewed = true
                    token = session.renewNow()
                    return@use null
                }
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val text = response.body.string()
                Timing.log("/player ${client.label}: body in ${(System.nanoTime() - started) / 1_000_000} ms, ${text.length} chars")
                return Json.parseToJsonElement(text).jsonObject
            } ?: continue
        }
    }

    internal fun body(client: PlayerClient, videoId: String, info: TvContext.Info): JsonObject = buildJsonObject {
        putJsonObject("context") {
            putJsonObject("client") {
                put("clientName", client.name)
                put("clientVersion", client.version)
                client.osName?.let { put("osName", it) }
                client.osVersion?.let { put("osVersion", it) }
                client.deviceMake?.let { put("deviceMake", it) }
                client.deviceModel?.let { put("deviceModel", it) }
                client.androidSdkVersion?.let { put("androidSdkVersion", it) }
                put("hl", language)
                put("gl", country)
                put("visitorData", info.visitorData)
            }
        }
        put("videoId", videoId)
        put("contentCheckOk", true)
        put("racyCheckOk", true)
        putJsonObject("playbackContext") {
            putJsonObject("contentPlaybackContext") {
                put("signatureTimestamp", info.signatureTimestamp)
                put("html5Preference", "HTML5_PREF_WANTS")
            }
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
