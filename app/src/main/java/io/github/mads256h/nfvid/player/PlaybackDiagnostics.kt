package io.github.mads256h.nfvid.player

import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import io.github.mads256h.nfvid.data.DtsOutput
import java.io.IOException

enum class Severity { Warning, Error }

/** Something that went wrong or degraded playback. [kind] groups repeats of the same problem. */
data class PlaybackIssue(
    val id: Long,
    val kind: String,
    val severity: Severity,
    val title: String,
    val detail: String,
    val positionMs: Long,
    val atMs: Long = SystemClock.elapsedRealtime(),
)

/** What the audio sink plays; [reencoded]: decoded audio encoded to Dolby Digital (see [SurroundEncoding]). */
data class AudioOutput(val encoding: Int, val sampleRate: Int, val channels: Int, val reencoded: Boolean = false) {
    val passthrough: Boolean get() = !Util.isEncodingLinearPcm(encoding)
}

/** Values that change continuously; read with [PlaybackDiagnostics.sample]. */
data class PlaybackSample(
    val bufferedMs: Long,
    val renderedFrames: Int,
    val droppedFrames: Int,
    val maxConsecutiveDropped: Int,
    /** Download speed in bit/s while loading; 0 until known. */
    val throughput: Long,
    /** Measured from frame timestamps; 0 until known. */
    val measuredFrameRate: Float,
)

/**
 * Watches playback: logs what is happening under the tag `nfvid.Player`,
 * keeps the current state for the stats panel and records [issues] for
 * anything that degrades playback. Call [tick] about once a second.
 *
 * [transfers] must be the transfer listener of the player's data source.
 *
 * All analytics callbacks arrive on the main thread, so the Compose state
 * here is only written from there.
 */
@OptIn(UnstableApi::class)
class PlaybackDiagnostics(
    private val player: ExoPlayer,
    private val display: Display?,
    private val transfers: TransferMonitor,
    private val surround: SurroundEncoding,
) : AnalyticsListener {
    private val frameRate = FrameRateMonitor().also(player::setVideoFrameMetadataListener)

    var videoFormat by mutableStateOf<Format?>(null)
        private set
    var audioFormat by mutableStateOf<Format?>(null)
        private set
    var videoDecoder by mutableStateOf<String?>(null)
        private set
    var audioDecoder by mutableStateOf<String?>(null)
        private set
    var audioOutput by mutableStateOf<AudioOutput?>(null)
        private set
    var videoSize by mutableStateOf(VideoSize.UNKNOWN)
        private set

    /** The selected subtitle track (see [MediaDescriptions.trackLabel]), or null when off. */
    var subtitleTrack by mutableStateOf<String?>(null)
        private set

    /** Whether the user asked for tunneled playback (the setting). */
    var tunnelingRequested by mutableStateOf(false)
        private set

    /**
     * Set when tunneled video stopped showing frames during playback (see
     * [checkTunneledFreeze]): this video then plays without tunneling.
     */
    var tunnelingFroze by mutableStateOf(false)
        private set

    private var tunnelingApplied = false

    /**
     * Called by the player screen with the setting, initially and whenever it
     * or [tunnelingFroze] changes. Returns whether the player should tunnel.
     */
    fun updateTunneling(requested: Boolean): Boolean {
        if (requested != tunnelingRequested) {
            tunnelingRequested = requested
            tunnelingFroze = false // a toggle tries again
            lastReportedAt.remove("tunneling-unavailable")
        }
        val apply = requested && !tunnelingFroze
        // Changing it mid-playback re-creates the renderers and empties the buffer.
        if (apply != tunnelingApplied && player.mediaItemCount > 0) expectRebuffer("Tunneling change")
        tunnelingApplied = apply
        return apply
    }

    /** Whether the current tracks actually play tunneled. */
    var tunnelingActive by mutableStateOf(false)
        private set

    var timeToFirstFrameMs by mutableStateOf<Long?>(null)
        private set

    /** Most recent last; at most [MAX_ISSUES]. */
    val issues = mutableStateListOf<PlaybackIssue>()

    private val createdAt = SystemClock.elapsedRealtime()
    private var nextIssueId = 0L
    private var hasBeenReady = false

    // Set while playback restarts after a seek or a tunneling change, which
    // empty the buffer on purpose: not a stall, and the network gets time to
    // refill it.
    private var seekStartedAt: Long? = null
    private var restartReason = "Seek"
    private var lastStartOrSeekAt = SystemClock.elapsedRealtime()
    private var stallStartedAt: Long? = null
    private var lastDroppedCount = 0
    private var lastDropAt = 0L
    private var recentDropped = 0
    private var ticksSinceStats = 0

    /**
     * The buffer has filled up since playback started or the last seek. Only
     * then does a shrinking buffer mean downloads are not keeping up: right
     * after starting, playback begins with ~2.5 s buffered by design.
     */
    private var bufferWasHealthy = false
    private val drain = DrainDetector()
    private val lastReportedAt = HashMap<String, Long>()

    /** Average bitrate of the file in bit/s, from its size and duration. */
    val averageBitrate: Long?
        get() {
            val length = transfers.contentLength ?: return null
            val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return null
            return length * 8 * 1000 / duration
        }

    fun sample(): PlaybackSample {
        val counters = player.videoDecoderCounters?.also { it.ensureUpdated() }
        return PlaybackSample(
            bufferedMs = player.totalBufferedDuration,
            renderedFrames = counters?.renderedOutputBufferCount ?: 0,
            droppedFrames = counters?.droppedBufferCount ?: 0,
            maxConsecutiveDropped = counters?.maxConsecutiveDroppedBufferCount ?: 0,
            throughput = transfers.throughput,
            measuredFrameRate = frameRate.frameRate,
        )
    }

    /** Periodic checks that have no event of their own. */
    fun tick() {
        checkTunneling()
        val sample = sample()
        checkTunneledFreeze(sample)
        if (player.isPlaying && ++ticksSinceStats >= STATS_LOG_TICKS) {
            ticksSinceStats = 0
            val counters = player.videoDecoderCounters
            Log.i(
                TAG,
                "Stats: position ${player.currentPosition} ms, rendered ${sample.renderedFrames}, " +
                    "dropped ${sample.droppedFrames}, skipped ${counters?.skippedOutputBufferCount ?: 0}, " +
                    "buffered ${sample.bufferedMs} ms",
            )
        }
        val newlyDropped = sample.droppedFrames - lastDroppedCount
        lastDroppedCount = sample.droppedFrames
        if (newlyDropped > 0) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastDropAt > DROP_WINDOW_MS) recentDropped = 0
            lastDropAt = now
            recentDropped += newlyDropped
            report(
                kind = "dropped-frames",
                severity = Severity.Warning,
                title = "Dropped $recentDropped video frame${if (recentDropped == 1) "" else "s"}",
                detail = "${sample.droppedFrames} dropped in total, at most ${sample.maxConsecutiveDropped} in a row",
                coalesceWithinMs = DROP_WINDOW_MS,
            )
        }

        val playing = player.isPlaying && seekStartedAt == null
        if (sample.bufferedMs >= HEALTHY_BUFFER_MS) bufferWasHealthy = true
        if (playing && bufferWasHealthy && sample.bufferedMs < LOW_BUFFER_MS &&
            player.duration - player.currentPosition > LOW_BUFFER_MS
        ) {
            bufferWasHealthy = false
            report(
                kind = "low-buffer",
                severity = Severity.Warning,
                title = "Buffer running low",
                detail = "${sample.bufferedMs / 100 / 10.0} s buffered, downloads are not keeping up",
                minIntervalMs = 30_000,
            )
        }

        // Downloads ramp up after starting or seeking; after that they are too
        // slow only if the buffer shrinks while loading (see DrainDetector).
        val now = SystemClock.elapsedRealtime()
        val settled = now - lastStartOrSeekAt > SETTLE_MS
        if (drain.update(now, playing && settled && transfers.loading, sample.bufferedMs) &&
            sample.bufferedMs < COMFORTABLE_BUFFER_MS
        ) {
            val speed = sample.throughput.takeIf { it > 0 }?.let { " at ${MediaDescriptions.mbps(it)}" } ?: ""
            val video = averageBitrate?.let { ", video averages ${MediaDescriptions.mbps(it)}" } ?: ""
            report(
                kind = "slow-network",
                severity = Severity.Warning,
                title = "Download too slow",
                detail = "Buffer fell from ${drain.drainedFromMs / 1000} s to ${sample.bufferedMs / 1000} s " +
                    "while downloading$speed$video",
                minIntervalMs = 60_000,
            )
        }
    }

    private var lastTunneledRendered = 0
    private var tunneledStillTicks = 0

    /**
     * Tunneled video is timed by the audio hardware clock: when the audio
     * stops (e.g. an audio track shorter than the video) the picture freezes
     * while the position keeps running. Detect it by the rendered-frame count
     * not moving during playback.
     */
    private fun checkTunneledFreeze(sample: PlaybackSample) {
        val stuck = tunnelingActive && player.isPlaying && seekStartedAt == null &&
            sample.renderedFrames == lastTunneledRendered
        lastTunneledRendered = sample.renderedFrames
        tunneledStillTicks = if (stuck) tunneledStillTicks + 1 else 0
        if (tunneledStillTicks == TUNNELED_FREEZE_TICKS) {
            tunnelingFroze = true
            report(
                kind = "tunneling-froze",
                severity = Severity.Warning,
                title = "Tunneled video froze: switched to normal playback",
                detail = "No frame was shown for $TUNNELED_FREEZE_TICKS s. Tunneled video follows the audio " +
                    "clock, so it stops when the audio does (e.g. an audio track shorter than the video)",
            )
        }
    }

    /**
     * Playback is about to rebuffer on purpose (a seek, a tunneling or track
     * change): not a stall, and the network gets time to refill the buffer.
     */
    fun expectRebuffer(reason: String) {
        val now = SystemClock.elapsedRealtime()
        restartReason = reason
        seekStartedAt = now
        bufferWasHealthy = false
        lastStartOrSeekAt = now
        stallStartedAt = null
    }

    /** The brightness setting does not work for this video (see DolbyVisionBrightness). */
    fun reportBrightnessFailed() = report(
        kind = "brightness-failed",
        severity = Severity.Warning,
        title = "Cannot change the brightness of this video",
        detail = "Its Dolby Vision metadata is in an unknown form, or the decoder refused it, so it plays unchanged",
    )

    private fun checkTunneling() {
        val active = player.isTunnelingEnabled
        if (active != tunnelingActive) {
            tunnelingActive = active
            Log.i(TAG, "Tunneled playback ${if (active) "active" else "inactive"}")
        }
        if (tunnelingRequested && !tunnelingFroze && !active && player.playbackState == Player.STATE_READY) {
            report(
                kind = "tunneling-unavailable",
                severity = Severity.Warning,
                title = "Tunneled playback is not available for this video",
                detail = "The video decoder (${videoDecoder ?: "?"}) or the audio output does not support it",
                minIntervalMs = Long.MAX_VALUE,
            )
        }
    }

    private fun report(
        kind: String,
        severity: Severity,
        title: String,
        detail: String,
        throwable: Throwable? = null,
        minIntervalMs: Long = 0,
        coalesceWithinMs: Long = 0,
    ) {
        val now = SystemClock.elapsedRealtime()
        lastReportedAt[kind]?.let { if (now - it < minIntervalMs) return }
        lastReportedAt[kind] = now
        val message = "$title: $detail"
        if (severity == Severity.Error) Log.e(TAG, message, throwable) else Log.w(TAG, message, throwable)

        val issue = PlaybackIssue(nextIssueId++, kind, severity, title, detail, player.currentPosition, now)
        val last = issues.lastOrNull()
        if (last != null && last.kind == kind && now - last.atMs < coalesceWithinMs) {
            issues[issues.lastIndex] = issue
        } else {
            issues += issue
            if (issues.size > MAX_ISSUES) issues.removeAt(0)
        }
    }

    // --- Playback state -----------------------------------------------------

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            expectRebuffer("Seek")
        }
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val now = SystemClock.elapsedRealtime()
        when (state) {
            Player.STATE_BUFFERING -> if (hasBeenReady && seekStartedAt == null) {
                stallStartedAt = now
                Log.w(TAG, "Stalled at ${eventTime.currentPlaybackPositionMs} ms with ${player.totalBufferedDuration} ms buffered")
            }

            Player.STATE_READY -> {
                hasBeenReady = true
                seekStartedAt?.let {
                    Log.i(TAG, "$restartReason: resumed at ${eventTime.currentPlaybackPositionMs} ms after ${now - it} ms")
                }
                seekStartedAt = null
                stallStartedAt?.let {
                    report(
                        kind = "stall",
                        severity = Severity.Warning,
                        title = "Playback stalled",
                        detail = "Waited ${(now - it) / 100 / 10.0} s for data",
                    )
                }
                stallStartedAt = null
            }

            Player.STATE_ENDED -> Log.i(TAG, "Playback ended")
        }
    }

    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
        if (timeToFirstFrameMs != null) return
        val elapsed = SystemClock.elapsedRealtime() - createdAt
        timeToFirstFrameMs = elapsed
        Log.i(TAG, "First frame rendered $elapsed ms after opening")
    }

    override fun onVideoSizeChanged(eventTime: AnalyticsListener.EventTime, videoSize: VideoSize) {
        this.videoSize = videoSize
    }

    // --- Formats and decoders -----------------------------------------------

    /**
     * ExoPlayer silently skips a track no decoder can handle and plays the rest,
     * e.g. audio over a black screen. Report it.
     */
    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        val subtitles = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }?.let { group ->
            (0 until group.length).firstOrNull(group::isTrackSelected)
                ?.let { MediaDescriptions.trackLabel(group.getTrackFormat(it), C.TRACK_TYPE_TEXT) }
        }
        if (subtitles != subtitleTrack) {
            subtitleTrack = subtitles
            Log.i(TAG, "Subtitles: ${subtitles ?: "off"}")
        }
        for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)) {
            val groups = tracks.groups.filter { it.type == type }
            if (groups.isEmpty() || groups.any { it.isSelected }) continue
            val format = groups.first().getTrackFormat(0)
            val support = groups.first().getTrackSupport(0)
            val what = if (type == C.TRACK_TYPE_VIDEO) "video" else "audio"
            report(
                kind = "unsupported-$what",
                severity = Severity.Error,
                title = "Cannot play the $what: ${MediaDescriptions.codecName(format.sampleMimeType)} is not supported",
                detail = when (support) {
                    C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_UNSUPPORTED_TYPE ->
                        "No hardware or software decoder for it"

                    C.FORMAT_EXCEEDS_CAPABILITIES -> "It exceeds what the decoder can handle (${Format.toLogString(format)})"

                    C.FORMAT_UNSUPPORTED_DRM -> "It is DRM protected"

                    else -> Format.toLogString(format)
                },
            )
        }
    }

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        videoFormat = format
        Log.i(TAG, "Video format: ${Format.toLogString(format)}")
        checkHdrSupport(format)
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        audioFormat = format
        Log.i(TAG, "Audio format: ${Format.toLogString(format)}")
    }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        val changed = decoderName != videoDecoder
        videoDecoder = decoderName
        Log.i(TAG, "Video decoder: $decoderName (init $initializationDurationMs ms)")
        // MediaCodec video decoders are hardware only (see createPlayer), so
        // anything else is the FFmpeg software fallback.
        if (changed && MediaDescriptions.isSoftwareDecoder(decoderName)) {
            // The decoder is created before onVideoInputFormatChanged: take the
            // format from the selected track.
            val format = player.currentTracks.groups
                .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                ?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
            report(
                kind = "software-video",
                severity = Severity.Warning,
                title = "Software decoding: no hardware decoder for ${MediaDescriptions.codecName(format?.sampleMimeType)}",
                detail = "Using $decoderName on the CPU; expect dropped frames at high resolutions and no HDR",
            )
        }
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        audioDecoder = decoderName
        Log.i(TAG, "Audio decoder: $decoderName (init $initializationDurationMs ms)")
    }

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, config: AudioSink.AudioTrackConfig) {
        val output = AudioOutput(
            config.encoding,
            config.sampleRate,
            Integer.bitCount(config.channelConfig),
            reencoded = surround.encodingFrom != null,
        )
        val changed = output != audioOutput
        audioOutput = output
        if (!changed) return // re-created after every seek
        Log.i(
            TAG,
            "Audio output: ${if (output.reencoded) {
                "re-encoded"
            } else if (output.passthrough) {
                "passthrough"
            } else {
                "decoded"
            }} " +
                "${MediaDescriptions.encoding(output.encoding)}, ${output.sampleRate} Hz, ${output.channels} ch",
        )
        val input = audioFormat
        // Decoding DTS is expected when the settings ask for it.
        val chosen = surround.mode != DtsOutput.Passthrough && input?.sampleMimeType in SurroundEncoding.DTS_MIME_TYPES
        if (!output.passthrough && input != null && MediaDescriptions.isPassthroughCapable(input.sampleMimeType) && !chosen) {
            report(
                kind = "no-passthrough",
                severity = Severity.Warning,
                title = "Audio is decoded, not passed through",
                detail = "${MediaDescriptions.codecName(input.sampleMimeType)} is not supported by the audio output, " +
                    "sending ${MediaDescriptions.encoding(output.encoding)} instead",
            )
        }
    }

    /** Warns when HDR video plays on a display mode without that kind of HDR. */
    private fun checkHdrSupport(format: Format) {
        val required = when {
            format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
            format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> Display.HdrCapabilities.HDR_TYPE_HDR10
            format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> Display.HdrCapabilities.HDR_TYPE_HLG
            else -> return
        }
        val mode = display?.mode ?: return
        if (required !in mode.supportedHdrTypes) {
            report(
                kind = "hdr-unsupported",
                severity = Severity.Warning,
                title = "Display mode does not support ${MediaDescriptions.dynamicRange(format)}",
                detail = "${mode.physicalWidth}x${mode.physicalHeight} @ ${MediaDescriptions.fps(mode.refreshRate)} Hz " +
                    "supports ${hdrTypeNames(mode.supportedHdrTypes).ifEmpty { "no HDR" }}",
            )
        }
    }

    // --- Network ------------------------------------------------------------

    override fun onIsLoadingChanged(eventTime: AnalyticsListener.EventTime, isLoading: Boolean) {
        transfers.loading = isLoading
        if (!isLoading) drain.pause()
    }

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        report(
            kind = "load-error",
            severity = Severity.Warning,
            title = "Network error, retrying",
            detail = generateSequence<Throwable>(error) { it.cause }.mapNotNull { it.message }.firstOrNull()
                ?: error.javaClass.simpleName,
            throwable = error,
            minIntervalMs = 5_000,
        )
    }

    // --- Errors -------------------------------------------------------------

    override fun onAudioUnderrun(
        eventTime: AnalyticsListener.EventTime,
        bufferSize: Int,
        bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long,
    ) {
        report(
            kind = "audio-underrun",
            severity = Severity.Warning,
            title = "Audio underrun",
            detail = "Audio output ran dry ($elapsedSinceLastFeedMs ms since last data)",
            coalesceWithinMs = 10_000,
        )
    }

    override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
        report("video-codec", Severity.Error, "Video decoder error", videoCodecError.message.orEmpty(), videoCodecError)
    }

    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
        report("audio-codec", Severity.Error, "Audio decoder error", audioCodecError.message.orEmpty(), audioCodecError)
    }

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        report("audio-sink", Severity.Error, "Audio output error", audioSinkError.message.orEmpty(), audioSinkError)
    }

    override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
        report("player-error", Severity.Error, "Playback failed", error.errorCodeName, error)
    }

    companion object {
        private const val TAG = "nfvid.Player"
        private const val MAX_ISSUES = 50
        private const val LOW_BUFFER_MS = 5_000L
        private const val HEALTHY_BUFFER_MS = 15_000L
        private const val COMFORTABLE_BUFFER_MS = 30_000L
        private const val SETTLE_MS = 30_000L
        private const val DROP_WINDOW_MS = 10_000L

        /** A stats line every 10 ticks (seconds) of playback, for measuring over adb. */
        private const val STATS_LOG_TICKS = 10
        private const val TUNNELED_FREEZE_TICKS = 3 // s, one tick per second

        fun hdrTypeNames(types: IntArray): String = types.joinToString(", ") {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
                Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
                else -> "type $it"
            }
        }
    }
}
