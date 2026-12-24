package org.voltr.antisocial.youtube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.voltr.antisocial.core.NotSignedIn
import org.voltr.antisocial.core.Track
import org.voltr.antisocial.core.VideoDetails
import java.io.IOException
import java.net.URLDecoder
import java.util.logging.Level
import java.util.logging.Logger

/* The fallback loop is SmartTube's (FormatInfoWrapper.kt, MIT, copyright (c) 2020-present yuliskov). */

private val LOG: Logger = Logger.getLogger("NewPipeYouTube")

/** What one client's /player answer holds, read from its JSON. */
internal data class PlayerInfo(
    val status: String,
    val reason: String?,
    val details: VideoDetails?,
    val live: Boolean,
    /** Every video-only MP4 with an address and ranges. Not yet narrowed to one per height. */
    val video: List<Track>,
    /** The AAC audio track to play, if there is one. */
    val audio: Track?,
    /** `streamingData.hlsManifestUrl`: segments that need no `n` unscrambling. */
    val hlsManifestUrl: String? = null,
    /** What streamingData held, for the log. */
    val streamingKeys: Set<String> = emptySet(),
    /** The signatures still to be solved, by the URL of the track that needs one. */
    val ciphers: Map<String, Cipher> = emptyMap(),
    /** What a history report takes from this answer. */
    val tracking: TrackingParameters? = null,
) {
    /** Playable means: OK, with something to put on screen and something to hear. */
    val playable get() = status == "OK" && video.isNotEmpty() && audio != null
}

/**
 * A scrambled signature from `signatureCipher`. The track's URL is refused until [s], solved
 * with the player the request named, is added to it as [parameter].
 */
internal data class Cipher(val s: String, val parameter: String)

/** The values in `playbackTracking`'s watch-time address that a report has to send back. */
internal data class TrackingParameters(val ei: String, val vm: String, val of: String)

/** A client that answered playable. */
internal data class Playable(val client: PlayerClient, val info: PlayerInfo)

/** No client could play the video. [message] is safe to show. */
internal class NoPlayableClient(override val message: String, val failures: List<String>) : Exception(message)

/**
 * Asks each client in turn until one answers playable. A client that fails, says unplayable,
 * or answers with nothing to play is skipped, and the next gets a go. The next video starts at
 * the client that last worked.
 */
internal class PlayerLookup(
    private val clients: List<PlayerClient>,
    private val fetch: suspend (PlayerClient, String, TvContext.Info) -> JsonObject,
) {
    @Volatile private var lastGood = 0

    suspend fun firstPlayable(videoId: String, page: TvContext.Info): Playable {
        val failures = mutableListOf<String>()
        var reason: String? = null
        var io: IOException? = null
        var answered = false
        val start = lastGood.coerceIn(clients.indices)
        for (step in clients.indices) {
            val index = (start + step) % clients.size
            val client = clients[index]
            val info = try {
                parsePlayer(fetch(client, videoId, page))
            } catch (e: NotSignedIn) {
                throw e
            } catch (e: IOException) {
                io = e
                failures += "${client.label}: ${e.message ?: e.javaClass.simpleName}"
                LOG.log(Level.WARNING, "YouTube client ${client.label} failed: ${e.javaClass.simpleName}: ${e.message}")
                continue
            }
            answered = true
            LOG.info("YouTube client ${client.label} for $videoId: ${info.status}, ${info.video.size} video and " +
                "${if (info.audio != null) 1 else 0} audio tracks, ${info.ciphers.size} formats ciphered, " +
                "hls=${info.hlsManifestUrl != null}, " +
                "streamingData=${info.streamingKeys}")
            if (info.playable) {
                lastGood = index
                return Playable(client, info)
            }
            val why = info.reason?.let { "${info.status}: $it" } ?: info.status
            failures += "${client.label}: $why"
            if (reason == null && info.status != "OK") reason = info.reason
            LOG.warning("YouTube client ${client.label} didn't play $videoId: $why" +
                if (info.status == "OK") " (no usable streams)" else "")
        }
        // Nothing but network failures: that's the real problem, not the video.
        if (io != null && !answered) throw io
        throw NoPlayableClient(
            reason?.let { "YouTube won't play this video: $it" } ?: "YouTube gave no playable streams for this video.",
            failures,
        )
    }
}

internal fun parsePlayer(json: JsonObject): PlayerInfo {
    val playability = json["playabilityStatus"] as? JsonObject
    val status = playability?.string("status") ?: "UNKNOWN"
    val reason = playability?.string("reason")
    val videoDetails = json["videoDetails"] as? JsonObject
    val streaming = json["streamingData"] as? JsonObject
    val formats = (streaming?.get("adaptiveFormats") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    val ciphers = HashMap<String, Cipher>()
    // Most videos come with plain URLs; some with the URL and a scrambled signature instead.
    val address = { format: JsonObject ->
        format.string("url") ?: format.string("signatureCipher")?.let { decodeCipher(it) }
            ?.let { (url, cipher) -> url.also { ciphers[it] = cipher } }
    }
    val video = formats.mapNotNull { videoTrack(it, address) }
    val audio = chooseAudioFormat(formats, address)

    val details = videoDetails?.let {
        VideoDetails(
            id = it.string("videoId").orEmpty(),
            title = it.string("title").orEmpty(),
            channel = it.string("author").orEmpty(),
            channelId = it.string("channelId"),
            durationSeconds = it.string("lengthSeconds")?.toLongOrNull() ?: 0,
            description = it.string("shortDescription").orEmpty(),
            views = it.string("viewCount")?.toLongOrNull(),
            likes = null,
            uploaded = publishDate(json),
        )
    }
    val live = videoDetails?.get("isLive")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true ||
        videoDetails?.get("isLiveContent")?.let { (it as? JsonPrimitive)?.booleanOrNull } == true && streaming?.get("hlsManifestUrl") != null
    return PlayerInfo(
        status, reason, details, live, video, audio,
        hlsManifestUrl = streaming?.string("hlsManifestUrl"),
        streamingKeys = streaming?.keys.orEmpty(),
        ciphers = ciphers,
        tracking = trackingParameters(json),
    )
}

private fun trackingParameters(json: JsonObject): TrackingParameters? {
    val watchtime = (json["playbackTracking"] as? JsonObject)?.get("videostatsWatchtimeUrl") as? JsonObject
    val url = watchtime?.string("baseUrl")?.toHttpUrlOrNull() ?: return null
    return TrackingParameters(
        ei = url.queryParameter("ei") ?: return null,
        vm = url.queryParameter("vm") ?: return null,
        of = url.queryParameter("of") ?: return null,
    )
}

/** The URL and signature in a `signatureCipher`, which is written like a query: `s=…&sp=sig&url=…`. */
private fun decodeCipher(text: String): Pair<String, Cipher>? {
    val fields = text.split('&').associate {
        it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrDefault("")
    }
    val url = fields["url"]?.takeIf { it.isNotEmpty() } ?: return null
    val s = fields["s"]?.takeIf { it.isNotEmpty() } ?: return null
    // yt-dlp's default when the answer doesn't name the parameter.
    return url to Cipher(s, fields["sp"]?.takeIf { it.isNotEmpty() } ?: "signature")
}

/** "2024-03-05T10:00:00-07:00" or "2024-03-05" -> "2024-03-05". */
private fun publishDate(json: JsonObject): String? =
    ((json["microformat"] as? JsonObject)?.get("playerMicroformatRenderer") as? JsonObject)
        ?.let { it.string("publishDate") ?: it.string("uploadDate") }
        ?.take(10)?.takeIf { it.length == 10 }

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.range(name: String): LongRange? {
    val range = this[name] as? JsonObject ?: return null
    val start = range.string("start")?.toLongOrNull() ?: return null
    val end = range.string("end")?.toLongOrNull() ?: return null
    return start..end
}

private fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull

private val MIME = Regex("""^(video|audio)/mp4;\s*codecs="([^"]+)"""")

/** Only MP4 tracks with an address and an index can be played in ranges; the rest are left out. */
private fun videoTrack(format: JsonObject, address: (JsonObject) -> String?): Track? {
    val (kind, codecs) = MIME.find(format.string("mimeType") ?: return null)?.destructured ?: return null
    if (kind != "video") return null
    val url = address(format) ?: return null
    val init = format.range("initRange") ?: return null
    val index = format.range("indexRange") ?: return null
    return Track(
        url = url,
        mimeType = "video/mp4",
        codecs = codecs,
        bitrate = format.long("bitrate")?.toInt() ?: format.long("averageBitrate")?.toInt() ?: 0,
        init = init,
        index = index,
        width = format.long("width")?.toInt() ?: 0,
        height = format.long("height")?.toInt() ?: 0,
        fps = format.long("fps")?.toInt() ?: 0,
        hdr = isHdr(codecs),
    )
}

/** AAC, in the original language if the video has dubs, without dynamic range compression. */
private fun chooseAudioFormat(formats: List<JsonObject>, address: (JsonObject) -> String?): Track? =
    formats
        .filter { f -> f["isDrc"]?.let { (it as? JsonPrimitive)?.booleanOrNull } != true }
        .filter { f -> f.string("xtags")?.contains("drc=1") != true }
        .mapNotNull { f ->
            val (kind, codecs) = MIME.find(f.string("mimeType") ?: return@mapNotNull null)?.destructured ?: return@mapNotNull null
            if (kind != "audio" || !codecs.startsWith("mp4a.40.2")) return@mapNotNull null
            val url = address(f) ?: return@mapNotNull null
            val track = Track(
                url = url,
                mimeType = "audio/mp4",
                codecs = codecs,
                bitrate = f.long("bitrate")?.toInt() ?: f.long("averageBitrate")?.toInt() ?: 0,
                init = f.range("initRange") ?: return@mapNotNull null,
                index = f.range("indexRange") ?: return@mapNotNull null,
                sampleRate = f.string("audioSampleRate")?.toIntOrNull() ?: 0,
                channels = f.long("audioChannels")?.toInt()?.takeIf { it > 0 } ?: 2,
            )
            val original = ((f["audioTrack"] as? JsonObject)?.get("audioIsDefault") as? JsonPrimitive)?.booleanOrNull
            Triple(track, original != false, f.long("averageBitrate") ?: track.bitrate.toLong())
        }
        .sortedWith(compareByDescending<Triple<Track, Boolean, Long>> { it.second }.thenByDescending { it.third })
        .firstOrNull()?.first
