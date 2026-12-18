package com.yuno

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector

/**
 * Yuno-owned playback engine facade (Phase 1).
 *
 * This deliberately preserves the existing Media3 pipeline and player instance.
 * Yuno owns the lifecycle boundary; Media3 remains the playback implementation
 * until later phases introduce independently validated capabilities.
 */
@OptIn(UnstableApi::class)
internal class YunoEngine(
    context: Context,
    mediaSourceFactory: MediaSource.Factory,
    loadControl: LoadControl,
) : AutoCloseable {

    val player: ExoPlayer = ExoPlayer.Builder(context, SyncedRenderersFactory(context))
        .setMediaSourceFactory(mediaSourceFactory)
        .setTrackSelector(
            DefaultTrackSelector(
                context,
                AdaptiveTrackSelection.Factory(
                    /* minDurationForQualityIncreaseMs = */ 2_000,
                    /* maxDurationForQualityDecreaseMs = */ 25_000,
                    /* minDurationToRetainAfterDiscardMs = */ 25_000,
                    /* bandwidthFraction = */ 0.75f,
                ),
            ).apply {
                setParameters(
                    buildUponParameters()
                        .setMaxVideoSize(3840, 2160)
                        .clearViewportSizeConstraints()
                        .setAllowVideoMixedMimeTypeAdaptiveness(true)
                        .setAllowVideoMixedDecoderSupportAdaptiveness(true)
                        .setAllowVideoNonSeamlessAdaptiveness(true),
                )
            },
        )
        .setLoadControl(loadControl)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(SeekStep.ms)
        .setSeekForwardIncrementMs(SeekStep.ms)
        .build()

    private var released = false

    fun release() {
        if (released) return
        released = true
        player.release()
    }

    override fun close() = release()
}
