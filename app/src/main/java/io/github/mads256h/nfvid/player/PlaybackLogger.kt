package io.github.mads256h.nfvid.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException

/**
 * Logs what playback is doing (decoders, formats, audio output) and anything
 * that degrades it (dropped frames, underruns, rebuffering, errors) under the
 * tag `nfvid.Player`.
 */
@OptIn(UnstableApi::class)
class PlaybackLogger : AnalyticsListener {
    private val createdAt = SystemClock.elapsedRealtime()
    private var hasBeenReady = false
    private var firstFrameRendered = false

    /** When the current seek started, or null when not seeking. */
    private var seekStartedAt: Long? = null

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            seekStartedAt = SystemClock.elapsedRealtime()
        }
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        when (state) {
            Player.STATE_BUFFERING ->
                if (hasBeenReady && seekStartedAt == null) {
                    Log.w(TAG, "Rebuffering at ${eventTime.currentPlaybackPositionMs} ms")
                }
            Player.STATE_READY -> {
                hasBeenReady = true
                seekStartedAt?.let {
                    Log.i(TAG, "Seek to ${eventTime.currentPlaybackPositionMs} ms took ${SystemClock.elapsedRealtime() - it} ms")
                }
                seekStartedAt = null
            }
            Player.STATE_ENDED -> Log.i(TAG, "Playback ended")
        }
    }

    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
        if (firstFrameRendered) return
        firstFrameRendered = true
        Log.i(TAG, "First frame rendered ${SystemClock.elapsedRealtime() - createdAt} ms after opening")
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        Log.i(TAG, "Video format: ${Format.toLogString(format)}")
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        Log.i(TAG, "Audio format: ${Format.toLogString(format)}")
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        Log.i(TAG, "Video decoder: $decoderName (init $initializationDurationMs ms)")
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        Log.i(TAG, "Audio decoder: $decoderName (init $initializationDurationMs ms)")
    }

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, config: AudioSink.AudioTrackConfig) {
        val mode = if (Util.isEncodingLinearPcm(config.encoding)) "PCM (decoded)" else "passthrough"
        Log.i(
            TAG,
            "Audio output: $mode, encoding ${config.encoding}, ${config.sampleRate} Hz, " +
                "channel mask 0x${Integer.toHexString(config.channelConfig)}, " +
                "tunneling ${config.tunneling}, offload ${config.offload}",
        )
    }

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        Log.w(TAG, "Dropped $droppedFrames video frames in $elapsedMs ms at ${eventTime.currentPlaybackPositionMs} ms")
    }

    override fun onAudioUnderrun(
        eventTime: AnalyticsListener.EventTime,
        bufferSize: Int,
        bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long,
    ) {
        Log.w(TAG, "Audio underrun (buffer $bufferSizeMs ms, $elapsedSinceLastFeedMs ms since last feed)")
    }

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        Log.w(TAG, "Load error for ${loadEventInfo.uri}", error)
    }

    override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
        Log.e(TAG, "Video codec error", videoCodecError)
    }

    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
        Log.e(TAG, "Audio codec error", audioCodecError)
    }

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        Log.e(TAG, "Audio sink error", audioSinkError)
    }

    override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
        Log.e(TAG, "Playback failed: ${error.errorCodeName}", error)
    }

    private companion object {
        const val TAG = "nfvid.Player"
    }
}
