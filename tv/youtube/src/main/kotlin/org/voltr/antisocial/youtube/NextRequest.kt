package org.voltr.antisocial.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.voltr.antisocial.core.VideoDetails
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The signed-in TV /player answer carries no title, channel name, description or view count, so
 * the video page's details come from /next, asked anonymously as the WEB client: it answers
 * even to an IP that /player bot-checks. The client's fields are SmartTube's WEB (MediaServiceCore,
 * innertube/utils/Constants.kt; MIT, copyright (c) 2020-present yuliskov).
 */

private const val NEXT_URL = "https://www.youtube.com/youtubei/v1/next?prettyPrint=false"
private const val WEB_VERSION = "2.20260907.06.00"
private const val WEB_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

/** What /next says about a video. Anything it didn't give is null. */
internal data class NextDetails(
    val title: String?,
    val channel: String?,
    val channelId: String?,
    val description: String?,
    val views: Long?,
    val likes: Long?,
    val uploaded: String?,
)

internal class NextRequests(private val http: OkHttpClient) {
    fun fetch(videoId: String): JsonObject {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", WEB_VERSION)
                    put("hl", "en")
                    put("gl", "US")
                }
            }
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }.toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(NEXT_URL).post(body)
            .header("User-Agent", WEB_USER_AGENT)
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", WEB_VERSION)
            .header("Origin", "https://www.youtube.com")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return Json.parseToJsonElement(response.body.string()).jsonObject
        }
    }
}

internal fun parseNext(json: JsonObject): NextDetails {
    val contents = json.path("contents", "twoColumnWatchNextResults", "results", "results", "contents") as? JsonArray
    fun renderer(name: String) = contents.orEmpty().firstNotNullOfOrNull { (it as? JsonObject)?.get(name) as? JsonObject }
    val primary = renderer("videoPrimaryInfoRenderer")
    val secondary = renderer("videoSecondaryInfoRenderer")

    val owner = secondary?.path("owner", "videoOwnerRenderer") as? JsonObject
    val ownerRun = ((owner?.get("title") as? JsonObject)?.get("runs") as? JsonArray)?.firstOrNull() as? JsonObject
    val browseId = owner?.path("navigationEndpoint", "browseEndpoint", "browseId").text()
        ?: (ownerRun?.path("navigationEndpoint", "browseEndpoint", "browseId")).text()

    return NextDetails(
        title = primary?.get("title").runsText(),
        channel = ownerRun?.get("text").text(),
        channelId = browseId,
        description = (secondary?.get("attributedDescription") as? JsonObject)?.get("content").text()
            ?: secondary?.get("description").runsText(),
        views = primary?.path("viewCount", "videoViewCountRenderer", "viewCount")?.let { it.text() ?: it.runsText() }?.let(::parseCount),
        likes = primary?.let(::likeText)?.let(::parseCount),
        uploaded = primary?.path("dateText", "simpleText").text()?.let(::parseDate),
    )
}

/** "9,955,723 views" -> 9955723, "102K" -> 102000, "No views" -> 0. */
internal fun parseCount(text: String): Long? {
    val t = text.trim()
    if (t.startsWith("No ", ignoreCase = true)) return 0
    val match = Regex("""([\d.,]+)\s*([KMB])?""").find(t) ?: return null
    val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
    val scale = when (match.groupValues[2]) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
    return Math.round(number * scale)
}

/** "Dec 7, 2026" -> "2026-12-07". Streams, premieres and the like say something else: null. */
internal fun parseDate(text: String): String? = try {
    LocalDate.parse(text.trim(), DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)).toString()
} catch (e: Exception) {
    null
}

/** The like button's label ("102K"), wherever this layout keeps it. */
private fun likeText(primary: JsonObject): String? {
    val buttons = primary.path("videoActions", "menuRenderer", "topLevelButtons") as? JsonArray ?: return null
    for (button in buttons) {
        val like = (button as? JsonObject)
            ?.path("segmentedLikeDislikeButtonViewModel", "likeButtonViewModel", "likeButtonViewModel",
                "toggleButtonViewModel", "toggleButtonViewModel", "defaultButtonViewModel", "buttonViewModel")
        like?.jsonObjectOrNull()?.get("title").text()?.let { return it }
    }
    return null
}

/** The player's value where it has one, /next's where it doesn't. */
internal fun mergeDetails(player: VideoDetails?, next: NextDetails?, videoId: String): VideoDetails {
    fun pick(fromPlayer: String?, fromNext: String?) = fromPlayer?.takeIf { it.isNotBlank() } ?: fromNext.orEmpty()
    return VideoDetails(
        id = videoId,
        title = pick(player?.title, next?.title),
        channel = pick(player?.channel, next?.channel),
        channelId = player?.channelId?.takeIf { it.isNotBlank() } ?: next?.channelId,
        durationSeconds = player?.durationSeconds ?: 0,
        description = pick(player?.description, next?.description),
        views = player?.views ?: next?.views,
        likes = player?.likes ?: next?.likes,
        uploaded = player?.uploaded ?: next?.uploaded,
    )
}

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonElement?.jsonObjectOrNull(): JsonObject? = this as? JsonObject

/** A title's runs joined, or its simpleText. */
private fun JsonElement?.runsText(): String? {
    val obj = this as? JsonObject ?: return null
    obj["simpleText"].text()?.let { return it }
    val runs = obj["runs"] as? JsonArray ?: return null
    return runs.joinToString("") { (it as? JsonObject)?.get("text").text().orEmpty() }.takeIf { it.isNotEmpty() }
}

private fun JsonElement.path(vararg keys: String): JsonElement? {
    var current: JsonElement? = this
    for (key in keys) current = (current as? JsonObject)?.get(key)
    return current
}
