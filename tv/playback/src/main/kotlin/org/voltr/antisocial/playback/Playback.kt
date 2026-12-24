package org.voltr.antisocial.playback

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import org.voltr.antisocial.core.Streams
import org.voltr.antisocial.core.VideoDetails
import org.voltr.antisocial.core.dashManifest
import org.voltr.antisocial.core.frameUrl

/** Above 1080p YouTube only offers AV1, which a stick can't decode in software. */
fun hasHardwareAv1(): Boolean =
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
        !codec.isEncoder &&
            codec.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AV1, ignoreCase = true) } &&
            if (Build.VERSION.SDK_INT >= 29) {
                codec.isHardwareAccelerated
            } else {
                !codec.name.startsWith("OMX.google.") && !codec.name.startsWith("c2.android.")
            }
    }

private fun manifestUri(videoId: String) = Uri.parse("https://www.youtube.com/watch?v=$videoId")

/** The title and channel show wherever the system shows what's playing: notification, lock screen. */
private fun mediaItem(details: VideoDetails): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(details.title)
        .setArtist(details.channel)
        .setArtworkUri(Uri.parse(frameUrl(details.id)))
        .build()
    return MediaItem.Builder().setUri(manifestUri(details.id)).setMediaMetadata(metadata).build()
}

/** New title and channel for what's playing. The same address, so nothing is loaded again. */
fun ExoPlayer.showDetails(details: VideoDetails) = replaceMediaItem(0, mediaItem(details))

/**
 * A player for extracted streams. It fetches from YouTube directly, in ranges, choosing the
 * quality itself. Nothing it fetches is charged: check-ins report what was watched.
 */
@OptIn(UnstableApi::class)
fun buildPlayer(context: Context, streams: Streams): ExoPlayer {
    val http = DefaultHttpDataSource.Factory()
        .setUserAgent(streams.headers["User-Agent"] ?: "anti-social")
        .setDefaultRequestProperties(streams.headers - "User-Agent")
        .setConnectTimeoutMs(15_000)
        .setReadTimeoutMs(20_000)
    val manifestUri = manifestUri(streams.details.id)
    val manifest = DashManifestParser().parse(manifestUri, dashManifest(streams).byteInputStream())
    val item = mediaItem(streams.details)
    val source = DashMediaSource.Factory(http).createMediaSource(manifest, item)
    return ExoPlayer.Builder(context)
        .setTrackSelector(DefaultTrackSelector(context))
        .build()
        .apply { setMediaSource(source) }
}

/** One choice on the quality button. A null override means let the player decide. */
data class Quality(val label: String, val override: TrackSelectionOverride?)

@OptIn(UnstableApi::class)
fun qualitiesOf(tracks: Tracks): List<Quality> {
    val choices = tracks.groups
        .filter { it.type == C.TRACK_TYPE_VIDEO }
        .flatMap { group ->
            (0 until group.length)
                .filter { group.isTrackSupported(it) && group.getTrackFormat(it).height > 0 }
                .map { index -> group.getTrackFormat(index).height to TrackSelectionOverride(group.mediaTrackGroup, index) }
        }
        .sortedByDescending { it.first }
        .distinctBy { it.first }
        .map { (height, override) -> Quality("${height}p", override) }
    return listOf(Quality("auto", null)) + choices
}

@OptIn(UnstableApi::class)
fun ExoPlayer.applyQuality(override: TrackSelectionOverride?) {
    val builder = trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
    if (override != null) builder.addOverride(override)
    trackSelectionParameters = builder.build()
}

/** Whether YouTube refused a stream URL, which goes stale after some hours. */
@OptIn(UnstableApi::class)
fun Throwable.isStaleStream(): Boolean =
    generateSequence(this) { it.cause }.any {
        it is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException && it.responseCode in setOf(403, 410)
    }
