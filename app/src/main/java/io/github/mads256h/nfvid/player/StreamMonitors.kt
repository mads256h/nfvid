package io.github.mads256h.nfvid.player

import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.video.VideoFrameMetadataListener

/**
 * Watches the HTTP transfers of the player's data source: picks the size of
 * the media file out of the response headers and measures download speed.
 *
 * Speed counts only time spent while the player wants data ([loading]): when
 * the buffer is full, ExoPlayer stops reading but keeps the connection open,
 * and that idle time says nothing about the network.
 *
 * Each request is logged when it ends (where in the file it started, how
 * much it read, how fast), under tag `nfvid.Player`: opening and seeking a
 * file are a series of such requests.
 *
 * Transfer callbacks run on the loading thread; the properties may be read
 * from any thread.
 */
@OptIn(UnstableApi::class)
class TransferMonitor : TransferListener {
    @Volatile
    var contentLength: Long? = null
        private set

    /** Measured download speed in bit/s, 0 until known. */
    @Volatile
    var throughput = 0L
        private set

    /** Whether the player is currently trying to load; set from the main thread. */
    @Volatile
    var loading = false
        set(value) {
            if (value && !field) restartTiming = true
            field = value
        }

    @Volatile
    private var restartTiming = true
    private var lastTransferNs = 0L
    private var windowBytes = 0L
    private var windowNs = 0L

    private var requestStartNs = 0L
    private var requestBytes = 0L

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        requestStartNs = SystemClock.elapsedRealtimeNanos()
        requestBytes = 0
        restartTiming = true
        if (contentLength != null || source !is HttpDataSource) return
        contentLength = MediaDescriptions.totalLength(source.responseHeaders, dataSpec.position)
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        requestBytes += bytesTransferred
        val now = SystemClock.elapsedRealtimeNanos()
        val since = now - lastTransferNs
        lastTransferNs = now
        if (restartTiming || !loading) {
            restartTiming = false
            return
        }
        windowBytes += bytesTransferred
        windowNs += since
        if (windowNs >= WINDOW_NS) {
            val rate = windowBytes * 8 * 1_000_000_000L / windowNs
            throughput = if (throughput == 0L) rate else (throughput * 2 + rate) / 3
            windowBytes = 0
            windowNs = 0
        }
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork) return
        val ms = (SystemClock.elapsedRealtimeNanos() - requestStartNs) / 1_000_000
        val rate = if (ms > 0) " (${MediaDescriptions.mbps(requestBytes * 8 * 1000 / ms)})" else ""
        Log.i(TAG, "HTTP request from byte ${dataSpec.position}: ${requestBytes / 1024} KB in $ms ms$rate")
    }

    private companion object {
        const val WINDOW_NS = 1_000_000_000L
        const val TAG = "nfvid.Player"
    }
}

/**
 * Measures the video frame rate from the timestamps of rendered frames, since
 * containers such as Matroska often do not declare it. Callbacks run on the
 * playback thread; [frameRate] may be read from any thread.
 */
@OptIn(UnstableApi::class)
class FrameRateMonitor : VideoFrameMetadataListener {
    private val deltas = LongArray(WINDOW)
    private var count = 0
    private var next = 0
    private var lastPresentationUs = C.TIME_UNSET

    /** Frames per second, or 0 until enough frames have been seen. */
    @Volatile
    var frameRate = 0f
        private set

    override fun onVideoFrameAboutToBeRendered(
        presentationTimeUs: Long,
        releaseTimeNs: Long,
        format: Format,
        mediaFormat: MediaFormat?,
    ) {
        val delta = presentationTimeUs - lastPresentationUs
        val continuous = lastPresentationUs != C.TIME_UNSET && delta in 1..MAX_FRAME_DURATION_US
        lastPresentationUs = presentationTimeUs
        if (!continuous) return // first frame, or a seek
        deltas[next] = delta
        next = (next + 1) % WINDOW
        if (count < WINDOW) count++
        if (count >= MIN_FRAMES) frameRate = estimate(deltas.copyOf(count))
    }

    companion object {
        private const val WINDOW = 240
        private const val MIN_FRAMES = 48
        private const val MAX_FRAME_DURATION_US = 250_000L

        /**
         * Mean frame duration, ignoring gaps from dropped frames (more than
         * 1.5 times the median). Averaging recovers rates like 23.976 from
         * millisecond timestamps (41 / 42 ms).
         */
        fun estimate(deltas: LongArray): Float {
            if (deltas.isEmpty()) return 0f
            val median = deltas.sortedArray()[deltas.size / 2]
            val regular = deltas.filter { it <= median * 3 / 2 }
            return (1_000_000.0 / regular.average()).toFloat()
        }
    }
}
