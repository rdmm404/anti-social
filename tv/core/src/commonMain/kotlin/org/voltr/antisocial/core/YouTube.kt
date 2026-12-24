package org.voltr.antisocial.core

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.delay

const val PLAYER_CHECK_MILLIS = 30 * 60 * 1000L

/**
 * Keeps videos quick to open: warms up, then looks for a new player now and then. The apps run
 * it while they're in the foreground, and cancel it when they leave.
 */
suspend fun YouTube.stayReady(): Nothing {
    warmUp()
    while (true) {
        delay(PLAYER_CHECK_MILLIS)
        checkPlayer()
    }
}

/**
 * Everything the apps get from YouTube itself, from the device's own connection (ADR 0001).
 * Android implements this with NewPipeExtractor in the youtube module.
 */
interface YouTube {
    /** Videos only: no Shorts, live streams or premieres. */
    suspend fun search(query: String): List<Video>

    /** The channel's newest videos. [id] is a UC… id or an @handle. */
    suspend fun channel(id: String): ChannelPage

    /**
     * The streams to play, with the video page's details: description, views, likes and date.
     * It answers as soon as there's something to play; see [Streams.fullDetails].
     */
    suspend fun streams(videoId: String): Streams

    /**
     * Does ahead of time what opening the first video would otherwise wait for. Nothing when
     * signed out of YouTube. It never fails.
     */
    suspend fun warmUp()

    /** Looks for a new YouTube player and prepares it if there is one. It never fails. */
    suspend fun checkPlayer()

    /** Sends one report to the account's watch history. It never fails. See [PlaybackReporter]. */
    suspend fun report(report: PlaybackReport)

    /** The first page of top-level comments, as YouTube orders them. */
    suspend fun comments(videoId: String): List<Comment>

    /** A playlist's name and videos, up to [limit] of them. [id] is a list= id. */
    suspend fun playlist(id: String, limit: Int = 500): YouTubePlaylist
}

/** YouTube wouldn't give us this. The message is safe to show. */
open class YouTubeError(message: String, cause: Throwable? = null) : Exception(message, cause)

data class VideoDetails(
    val id: String,
    val title: String,
    val channel: String,
    val channelId: String?,
    val durationSeconds: Long,
    /** Plain text, links and timestamps written out. */
    val description: String = "",
    val views: Long? = null,
    /** NewPipe only gives likes on the video page, not in lists. */
    val likes: Long? = null,
    /** The upload date, as YYYY-MM-DD. */
    val uploaded: String? = null,
)

/**
 * One MP4 track that can be fetched in byte ranges: the init segment, then a sidx index that
 * maps the rest. Media3 reads the index itself, so seeking fetches only what it lands on.
 */
data class Track(
    val url: String,
    /** "video/mp4" or "audio/mp4". */
    val mimeType: String,
    /** RFC 6381, such as "avc1.640028" or "mp4a.40.2". */
    val codecs: String,
    val bitrate: Int,
    val init: LongRange,
    val index: LongRange,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    /** Audio only. */
    val sampleRate: Int = 0,
    val channels: Int = 2,
    val hdr: Boolean = false,
)

data class Streams(
    val details: VideoDetails,
    /** Lowest first, one per height. */
    val video: List<Track>,
    val audio: Track,
    /** Headers YouTube expects when fetching these tracks, such as the client's user agent. */
    val headers: Map<String, String> = emptyMap(),
    /**
     * [details] completed, when some of them were still on their way. It never fails: what
     * couldn't be had stays as it is in [details]. Null when [details] already has everything.
     */
    val fullDetails: Deferred<VideoDetails>? = null,
    /** For reporting the playback to the account's history. Null when the answer had none. */
    val tracking: Tracking? = null,
)

/**
 * The tracks to offer, from everything YouTube lists for a video.
 *
 * H.264 plays everywhere, so it's used up to 1080p, the highest YouTube encodes it. Above
 * that only AV1 fits, and only on devices that can decode it in hardware. Within a height
 * the highest frame rate wins. HDR is left out: it looks wrong on SDR screens.
 */
fun chooseVideoTracks(candidates: List<Track>, maxHeight: Int = 2160): List<Track> =
    candidates
        .filter { it.height in 1..maxHeight && !it.hdr }
        .filter { if (it.height <= MAX_H264_HEIGHT) it.codecs.startsWith("avc1") else it.codecs.startsWith("av01") }
        .groupBy { it.height }
        .map { (_, sameHeight) -> sameHeight.maxWith(compareBy<Track> { it.fps }.thenBy { it.bitrate }) }
        .sortedBy { it.height }

const val MAX_H264_HEIGHT = 1080
