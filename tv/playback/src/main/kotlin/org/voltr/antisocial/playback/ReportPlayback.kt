package org.voltr.antisocial.playback

import androidx.media3.common.Player
import org.voltr.antisocial.core.PlaybackReporter

/** The playhead, as a report gives it. */
val Player.positionSeconds: Double get() = currentPosition / 1000.0

/**
 * Tells [reporter] when this player starts, pauses and finishes. Both apps use it. The minute
 * reports and leaving are the owner's to call, from its loop and before releasing the player.
 */
fun Player.reportTo(reporter: PlaybackReporter) = addListener(object : Player.Listener {
    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) reporter.playing(positionSeconds)
    }

    // Not isPlaying going false, which a seek or a stall does too.
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) reporter.paused(positionSeconds)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) reporter.ended(positionSeconds)
    }
})
