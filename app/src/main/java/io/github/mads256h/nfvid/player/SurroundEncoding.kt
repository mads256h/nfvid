package io.github.mads256h.nfvid.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.FfmpegAc3Encoder
import io.github.mads256h.nfvid.data.DtsOutput
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val TAG = "nfvid.Player"

/**
 * What to do with DTS (the [DtsOutput] setting), shared by the player's
 * audio sink ([SurroundEncodingAudioSink]) and the diagnostics.
 *
 * Unless [mode] is [DtsOutput.Passthrough], DTS is never passed through (the
 * TV's audio output claims DTS even when the sound bar behind it can't play
 * it) but decoded. With [DtsOutput.DolbyDigital], all decoded audio with
 * more than two channels is then encoded to Dolby Digital (AC-3, 5.1 at
 * most) and passed through, so the sound bar still gets surround over HDMI
 * ARC / eARC and tunneled playback keeps working. With [DtsOutput.Pcm] it
 * goes out as PCM: lossless, but surround PCM needs eARC.
 */
@OptIn(UnstableApi::class)
class SurroundEncoding {
    @Volatile
    var mode = DtsOutput.Passthrough
        set(value) {
            if (field == value) return
            field = value
            // Let the player choose the audio renderer again (DTS support changed).
            listener?.onAudioCapabilitiesChanged()
        }

    /** The format encoded from, while encoding; set on the playback thread. */
    @Volatile
    var encodingFrom: Format? = null
        internal set

    @Volatile
    internal var listener: AudioSink.Listener? = null

    companion object {
        /** Dolby Digital's highest bit rate, the usual one for 5.1 on discs. */
        const val BITRATE = 640_000

        val DTS_MIME_TYPES = setOf(MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS)

        /** Whether decoded PCM in [format] is encoded (more than two channels). */
        fun shouldEncode(format: Format) = format.sampleMimeType == MimeTypes.AUDIO_RAW &&
            format.channelCount > 2 &&
            (format.pcmEncoding == C.ENCODING_PCM_16BIT || format.pcmEncoding == C.ENCODING_PCM_FLOAT)

        /**
         * Presentation time of encoded frame [frameIndex] (0 = the first after
         * [startUs]): the encoder delays its output by [delay] samples.
         */
        fun framePresentationTimeUs(startUs: Long, frameIndex: Long, frameSize: Int, delay: Int, sampleRate: Int) =
            startUs + (frameIndex * frameSize - delay) * C.MICROS_PER_SECOND / sampleRate
    }
}

/**
 * Wraps the real sink: see [SurroundEncoding]. Everything else is passed on
 * unchanged. Runs on the playback thread.
 */
@OptIn(UnstableApi::class)
class SurroundEncodingAudioSink(sink: AudioSink, private val control: SurroundEncoding) : ForwardingAudioSink(sink) {
    private var encoder: FfmpegAc3Encoder? = null
    private var startUs = C.TIME_UNSET
    private var encodedFrames = 0L

    /** Encoded frames waiting for the sink, oldest first, and their times. */
    private val pending = ArrayDeque<ByteBuffer>()
    private val pendingTimesUs = ArrayDeque<Long>()
    private val spare = ArrayList<ByteBuffer>()
    private var inputCopy: ByteBuffer? = null
    private var endOfStream = false

    override fun setListener(listener: AudioSink.Listener) {
        control.listener = listener
        super.setListener(listener)
    }

    override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int =
        if (control.mode != DtsOutput.Passthrough && format.sampleMimeType in SurroundEncoding.DTS_MIME_TYPES) {
            AudioSink.SINK_FORMAT_UNSUPPORTED
        } else {
            super.getFormatSupport(format)
        }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        releaseEncoder()
        if (control.mode == DtsOutput.DolbyDigital && SurroundEncoding.shouldEncode(format)) {
            val created = FfmpegAc3Encoder.create(
                format.channelCount,
                format.sampleRate,
                format.pcmEncoding == C.ENCODING_PCM_FLOAT,
                SurroundEncoding.BITRATE,
            )
            val ac3 = created?.let {
                Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_AC3)
                    .setChannelCount(it.outputChannelCount)
                    .setSampleRate(it.outputSampleRate)
                    .setAverageBitrate(SurroundEncoding.BITRATE)
                    .setPeakBitrate(SurroundEncoding.BITRATE)
                    .setLanguage(format.language)
                    .build()
            }
            if (created != null && ac3 != null && super.getFormatSupport(ac3) == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY) {
                super.configure(
                    AudioSink.AudioSinkConfig.Builder(ac3)
                        .setTimeline(audioSinkConfig.timeline)
                        .setMediaPeriodId(audioSinkConfig.mediaPeriodId)
                        .build(),
                )
                encoder = created
                control.encodingFrom = format
                Log.i(
                    TAG,
                    "Encoding ${format.channelCount} ch ${format.sampleRate} Hz PCM to Dolby Digital " +
                        "${created.outputChannelCount} ch ${created.outputSampleRate} Hz, ${SurroundEncoding.BITRATE / 1000} kbit/s",
                )
                return
            }
            created?.release()
            Log.w(TAG, if (created == null) "Can't create the Dolby Digital encoder" else "The audio output doesn't take Dolby Digital")
        }
        control.encodingFrom = null
        super.configure(audioSinkConfig)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val encoder = encoder ?: return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        if (!drainPending()) return false
        if (startUs == C.TIME_UNSET) startUs = presentationTimeUs
        if (!encoder.queue(direct(buffer))) throw AudioSink.WriteException(0, Format.Builder().build(), false)
        buffer.position(buffer.limit())
        encodeFrames(encoder, pad = false)
        drainPending()
        return true
    }

    override fun playToEndOfStream() {
        val encoder = encoder ?: return super.playToEndOfStream()
        if (!endOfStream) {
            encodeFrames(encoder, pad = true)
            endOfStream = true
        }
        if (drainPending()) super.playToEndOfStream()
    }

    override fun isEnded(): Boolean {
        if (encoder != null && endOfStream && pending.isNotEmpty()) {
            if (drainPending()) super.playToEndOfStream()
            return false
        }
        return super.isEnded()
    }

    override fun hasPendingData() = pending.isNotEmpty() || super.hasPendingData()

    override fun flush() {
        clearPending()
        encoder?.reset()
        super.flush()
    }

    override fun reset() {
        releaseEncoder()
        super.reset()
    }

    override fun release() {
        releaseEncoder()
        super.release()
    }

    private fun encodeFrames(encoder: FfmpegAc3Encoder, pad: Boolean) {
        while (true) {
            val frame = spare.removeLastOrNull()
                ?: ByteBuffer.allocateDirect(FfmpegAc3Encoder.MAX_FRAME_BYTES).order(ByteOrder.nativeOrder())
            if (!encoder.encode(frame, pad)) {
                spare.add(frame)
                return
            }
            pending.addLast(frame)
            pendingTimesUs.addLast(
                SurroundEncoding.framePresentationTimeUs(
                    startUs,
                    encodedFrames++,
                    encoder.frameSize,
                    encoder.delay,
                    encoder.outputSampleRate,
                ),
            )
        }
    }

    /** Hands encoded frames to the sink; returns whether all were taken. */
    private fun drainPending(): Boolean {
        while (pending.isNotEmpty()) {
            val frame = pending.first()
            if (!super.handleBuffer(frame, pendingTimesUs.first(), 1)) return false
            spare.add(pending.removeFirst())
            pendingTimesUs.removeFirst()
        }
        return true
    }

    /** The encoder reads PCM straight from memory: copy if [buffer] isn't direct. */
    private fun direct(buffer: ByteBuffer): ByteBuffer {
        if (buffer.isDirect) return buffer
        val copy = inputCopy?.takeIf { it.capacity() >= buffer.remaining() }
            ?: ByteBuffer.allocateDirect(buffer.remaining()).also { inputCopy = it }
        copy.clear()
        copy.put(buffer.duplicate())
        copy.flip()
        return copy
    }

    private fun clearPending() {
        while (pending.isNotEmpty()) spare.add(pending.removeFirst())
        pendingTimesUs.clear()
        startUs = C.TIME_UNSET
        encodedFrames = 0
        endOfStream = false
    }

    private fun releaseEncoder() {
        clearPending()
        encoder?.release()
        encoder = null
        control.encodingFrom = null
    }
}
