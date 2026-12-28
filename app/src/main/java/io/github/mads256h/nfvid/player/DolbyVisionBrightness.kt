package io.github.mads256h.nfvid.player

import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.ForwardingMediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Brightens HDR video while it plays, with Dolby Vision metadata (see
 * [DolbyVisionRpu]) changed on its way into the decoder.
 *
 * HDR10 and HDR10+ video (HEVC) has no such metadata. While it is brightened it
 * plays through the Dolby Vision decoder, with metadata made here: the picture
 * data of Dolby Vision profile 8.1 is the same as HDR10's. Changing between
 * the two needs a new decoder, see [needsRestart].
 *
 * Dolby Vision profile 7 played as 8.1 ([DolbyVisionProfile7]) loses its
 * enhancement layer and gets converted RPUs here too, before the change.
 */
@OptIn(UnstableApi::class)
class DolbyVisionBrightness {
    private enum class Video { Other, DolbyVision, Hdr10, Hdr10AsDolbyVision }

    private var video by mutableStateOf(Video.Other)

    /** The scene's stated peak brightness, in PQ; null if unknown. */
    private var scenePeak by mutableStateOf<Double?>(null)

    /** How much to brighten, 0 (the video as it is) to [MAX_LEVEL]. Changes show within about a second. */
    var level by mutableIntStateOf(0)

    /** Whether [level] has an effect on the current video. */
    val available get() = video != Video.Other

    /** The decoder playing HDR10 video as Dolby Vision, instead of the one the player knows of; null if none. */
    var convertingDecoder by mutableStateOf<String?>(null)
        private set

    /** Whether the player must be stopped and prepared again for [level] to take effect. */
    val needsRestart get() = if (level > 0) video == Video.Hdr10 else video == Video.Hdr10AsDolbyVision

    /** Whether the current video's brightness could not be changed. */
    var failed by mutableStateOf(false)
        private set

    /**
     * The highest level without visible cost: above it the brightest parts of
     * the scene pass 1000 nits, where TVs (and [BrightnessCurve]) compress
     * them. With an unknown peak: where highlights lose over a third of their contrast.
     */
    val safeLevel: Int
        get() {
            val peak = scenePeak ?: return MAX_LEVEL * 6 / 10
            return (MAX_LEVEL downTo 1).firstOrNull { CURVES[it](peak) <= BrightnessCurve.PQ_1000_NITS } ?: 0
        }

    /** Wraps the video decoders made by [factory]. */
    fun wrap(factory: MediaCodecAdapter.Factory) = MediaCodecAdapter.Factory { configuration ->
        if (!MimeTypes.isVideo(configuration.codecInfo.codecMimeType)) return@Factory factory.createAdapter(configuration)
        scenePeak = null
        convertingDecoder = null
        failed = false
        if (configuration.codecInfo.codecMimeType == MimeTypes.VIDEO_DOLBY_VISION) {
            video = Video.DolbyVision
            val profile7 = configuration.format.customData is DolbyVisionProfile7.Converted
            return@Factory Adapter(factory.createAdapter(configuration), null, profile7)
        }
        val dolbyVision = dolbyVisionConfiguration(configuration)
        val peak = peakNits(configuration.format)
        if (peak.content > 0) scenePeak = pq(peak.content)
        if (dolbyVision != null && level > 0) {
            try {
                val adapter = factory.createAdapter(dolbyVision)
                Log.i(TAG, "Playing HDR10 as Dolby Vision with ${dolbyVision.codecInfo.name} to change the brightness")
                video = Video.Hdr10AsDolbyVision
                convertingDecoder = dolbyVision.codecInfo.name
                return@Factory Adapter(adapter, pq(peak.mastering), false)
            } catch (e: Exception) {
                Log.w(TAG, "The Dolby Vision decoder does not take this HDR10 video", e)
                video = Video.Other
                failed = true
            }
        } else {
            video = if (dolbyVision != null) Video.Hdr10 else Video.Other
        }
        factory.createAdapter(configuration)
    }

    /** [from] changed to decode HDR10 as Dolby Vision profile 8; null if that is not possible. */
    private fun dolbyVisionConfiguration(from: MediaCodecAdapter.Configuration): MediaCodecAdapter.Configuration? {
        if (from.codecInfo.codecMimeType != MimeTypes.VIDEO_H265 || from.crypto != null) return null
        if (from.format.colorInfo?.colorTransfer != C.COLOR_TRANSFER_ST2084) return null
        val tunneled = from.mediaFormat.containsFeature(CodecCapabilities.FEATURE_TunneledPlayback) &&
            from.mediaFormat.getFeatureEnabled(CodecCapabilities.FEATURE_TunneledPlayback)
        val decoder = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, tunneled).firstOrNull { info ->
            info.hardwareAccelerated && info.profileLevels.any { it.profile == CodecProfileLevel.DolbyVisionProfileDvheSt }
        } ?: return null
        val format = MediaFormat(from.mediaFormat).apply {
            setString(MediaFormat.KEY_MIME, MimeTypes.VIDEO_DOLBY_VISION)
            setInteger(MediaFormat.KEY_PROFILE, CodecProfileLevel.DolbyVisionProfileDvheSt)
            removeKey(MediaFormat.KEY_LEVEL)
        }
        return MediaCodecAdapter.Configuration.createForVideoDecoding(decoder, format, from.format, from.surface, null)
    }

    private class Peak(val mastering: Int, val content: Int)

    /** The peaks stated in the static HDR metadata (CTA-861.3, as in [MediaFormat.KEY_HDR_STATIC_INFO]). */
    private fun peakNits(format: Format): Peak {
        val info = format.colorInfo?.hdrStaticInfo
        if (info == null || info.size < 25) return Peak(DEFAULT_MASTERING_NITS, 0)
        val data = ByteBuffer.wrap(info).order(ByteOrder.LITTLE_ENDIAN)
        fun nits(at: Int) = data.getShort(at).toInt() and 0xFFFF
        return Peak(nits(17).takeIf { it in 100..10_000 } ?: DEFAULT_MASTERING_NITS, nits(21))
    }

    /**
     * @param convertedPeak for HDR10 as Dolby Vision: the mastering display's peak in PQ.
     * @param profile7 Dolby Vision profile 7 played as 8.1 (see [DolbyVisionProfile7]).
     */
    private inner class Adapter(
        private val codec: MediaCodecAdapter,
        private val convertedPeak: Double?,
        private val profile7: Boolean,
    ) : ForwardingMediaCodecAdapter(codec) {
        // Made metadata is the same for every frame of a level.
        private var madeRpu: ByteArray? = null
        private var madeLevel = -1

        override fun queueInputBuffer(index: Int, offset: Int, size: Int, presentationTimeUs: Long, flags: Int) {
            val isFrame = size > 0 && flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
            val buffer = if (isFrame) codec.getInputBuffer(index) else null
            val newSize = if (buffer != null) brighten(buffer, offset, size) else size
            super.queueInputBuffer(index, offset, newSize, presentationTimeUs, flags)
        }

        private var profile7Logged = false

        /**
         * Changes or adds the RPU at the end of the frame, and for [profile7]
         * drops the enhancement layer before it; returns the frame's new size.
         */
        private fun brighten(buffer: ByteBuffer, offset: Int, size: Int): Int {
            val end = offset + size
            val level = level
            val start = findRpu(buffer, offset, end)
            if (start >= 0) {
                val original = ByteArray(end - start)
                for (i in original.indices) original[i] = buffer.get(start + i)
                var nal = original
                var at = start // where the RPU goes, after a start code
                if (profile7) {
                    val layer = enhancementLayerStart(buffer, offset, start)
                    if (layer >= 0) at = layer + START_CODE.size
                    val converted = DolbyVisionRpu.toProfile81(nal)
                    if (converted != null) nal = converted
                    if (!profile7Logged) {
                        profile7Logged = true
                        Log.i(
                            TAG,
                            "Profile 7 as 8.1: enhancement layer ${if (layer >= 0) "${start - layer} bytes, dropped" else "not found"}, " +
                                "RPU ${if (converted != null) "converted" else "left as it is"}",
                        )
                    }
                }
                val result = DolbyVisionRpu.brighten(nal, CURVES[level])
                if (result != null && result.scenePeak != scenePeak) scenePeak = result.scenePeak
                if (level > 0) {
                    if (result != null) nal = result.nal else cannotBrighten(found = true)
                }
                if (at == start && nal === original) return size
                if (at != start) write(buffer, at - START_CODE.size, START_CODE)
                return if (write(buffer, at, nal)) at + nal.size - offset else size
            } else if (convertedPeak != null) {
                if (madeLevel != level) {
                    madeRpu = START_CODE + DolbyVisionRpu.make(convertedPeak, CURVES[level])
                    madeLevel = level
                }
                val rpu = checkNotNull(madeRpu)
                if (write(buffer, end, rpu)) return size + rpu.size
            } else if (level == 0) {
                return size
            }
            cannotBrighten(found = false)
            return size
        }

        private fun cannotBrighten(found: Boolean) {
            if (!failed) Log.w(TAG, "Cannot brighten a frame: no usable RPU (found: $found)")
            failed = true
        }

        private fun write(buffer: ByteBuffer, at: Int, bytes: ByteArray): Boolean {
            if (at + bytes.size > buffer.capacity()) return false
            buffer.limit(buffer.capacity())
            for (i in bytes.indices) buffer.put(at + i, bytes[i])
            return true
        }

        /**
         * Where the enhancement layer before the RPU at [rpu] (after its start
         * code) begins, at its first start code; -1 if there is none. Profile
         * 7 in one track carries it as NAL units of type 63 (UNSPEC63), each
         * an enhancement layer NAL unit, between the picture and the RPU.
         * Searched backwards: NAL unit data never holds 00 00 01.
         */
        private fun enhancementLayerStart(buffer: ByteBuffer, offset: Int, rpu: Int): Int {
            var first = -1
            var next = rpu - 3 // the start code of the NAL unit after the one searched for
            while (true) {
                var i = next - 3
                while (i >= offset && !(buffer.get(i).toInt() == 0 && buffer.get(i + 1).toInt() == 0 && buffer.get(i + 2).toInt() == 1)) i--
                if (i < offset || (buffer.get(i + 3).toInt() shr 1 and 0x3F) != ENHANCEMENT_LAYER_NAL) return first
                first = if (i > offset && buffer.get(i - 1).toInt() == 0) i - 1 else i
                next = i
            }
        }

        /** The position after the start code of the RPU, the frame's last NAL unit, or -1. */
        private fun findRpu(buffer: ByteBuffer, offset: Int, end: Int): Int {
            for (i in end - 5 downTo maxOf(offset, end - MAX_RPU_SIZE)) {
                if (buffer.get(i).toInt() == 0 && buffer.get(i + 1).toInt() == 0 && buffer.get(i + 2).toInt() == 1) {
                    val isRpu = buffer.get(i + 3).toInt() == 0x7C && buffer.get(i + 4).toInt() == 1
                    return if (isRpu) i + 3 else -1
                }
            }
            return -1
        }
    }

    companion object {
        const val MAX_LEVEL = 10

        /** One per level: level 5 turns 60 nits into about 120, level 10 into about 230. */
        private val CURVES = List(MAX_LEVEL + 1) { BrightnessCurve(it * BrightnessCurve.MAX_BOOST / MAX_LEVEL) }

        private const val TAG = "nfvid.Player"
        private const val MAX_RPU_SIZE = 4096
        private const val DEFAULT_MASTERING_NITS = 1000
        private val START_CODE = byteArrayOf(0, 0, 0, 1)
        private const val ENHANCEMENT_LAYER_NAL = 63
    }
}
