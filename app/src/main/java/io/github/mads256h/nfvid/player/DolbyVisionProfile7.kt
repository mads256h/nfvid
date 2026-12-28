package io.github.mads256h.nfvid.player

import android.media.MediaCodecInfo.CodecProfileLevel
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.text.SubtitleParser

private const val TAG = "nfvid.Player"

/**
 * Plays Dolby Vision profile 7 (Blu-ray: a base layer plus an enhancement
 * layer) as profile 8.1 where no decoder takes profile 7, as on the test TV:
 * there Media3 rates profile 7 as beyond the decoders and plays it on
 * whichever Dolby Vision decoder comes first, never tunneled.
 *
 * When [enabled], the extractors ([wrap]) report such video as profile 8
 * (`dvhe.08.LL`, marked with [Converted]), so Media3 picks the profile 8
 * decoder, and [DolbyVisionBrightness] drops the enhancement layer from each
 * frame and converts its RPU ([DolbyVisionRpu.toProfile81]). The base layer
 * is HDR10 graded on its own; a full enhancement layer (FEL) adds detail the
 * picture then lacks, a minimal one (MEL) nothing.
 */
@OptIn(UnstableApi::class)
class DolbyVisionProfile7 {
    @Volatile
    var enabled = true

    /** Marks a format converted from profile 7 ([Format.customData]); [codecs] is the original. */
    class Converted(val codecs: String)

    /**
     * [factory] with the video formats of its extractors converted (see the
     * class). Kotlin's delegation leaves out Java's default methods, so the
     * wrappers forward those themselves (the player sets up subtitle parsing
     * through them).
     */
    fun wrap(factory: ExtractorsFactory): ExtractorsFactory = object : ExtractorsFactory {
        override fun createExtractors() = factory.createExtractors().map(::ConvertingExtractor).toTypedArray<Extractor>()

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>) =
            factory.createExtractors(uri, responseHeaders).map(::ConvertingExtractor).toTypedArray<Extractor>()

        @Deprecated("Deprecated in Media3")
        @Suppress("DEPRECATION")
        override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean) = apply {
            factory.experimentalSetTextTrackTranscodingEnabled(enabled)
        }

        override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory) = apply {
            factory.setSubtitleParserFactory(subtitleParserFactory)
        }

        override fun experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParse: Int) = apply {
            factory.experimentalSetCodecsToParseWithinGopSampleDependencies(codecsToParse)
        }

        override fun setParseHagcMetadata(parseHagcMetadata: Boolean) = apply {
            factory.setParseHagcMetadata(parseHagcMetadata)
        }
    }

    private inner class ConvertingExtractor(private val extractor: Extractor) : Extractor by extractor {
        override fun init(output: ExtractorOutput) = extractor.init(ConvertingOutput(output))

        override fun getSniffFailureDetails(): List<SniffFailure> = extractor.sniffFailureDetails

        override fun getUnderlyingImplementation(): Extractor = extractor.underlyingImplementation
    }

    private inner class ConvertingOutput(private val output: ExtractorOutput) : ExtractorOutput {
        override fun track(id: Int, type: Int): TrackOutput = ConvertingTrack(output.track(id, type))

        override fun endTracks() = output.endTracks()

        override fun seekMap(seekMap: SeekMap) = output.seekMap(seekMap)
    }

    private inner class ConvertingTrack(private val track: TrackOutput) : TrackOutput by track {
        override fun format(format: Format) = track.format(if (enabled) convert(format) ?: format else format)

        override fun durationUs(durationUs: Long) = track.durationUs(durationUs)

        // Delegation alone would call the interface's defaults, not these.
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean) =
            track.sampleData(input, length, allowEndOfInput)

        override fun sampleData(data: ParsableByteArray, length: Int) = track.sampleData(data, length)
    }

    /** Whether the device decodes profile 7 itself (then nothing is converted). */
    private val decodesProfile7 by lazy {
        val decoders = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false)
        val profile7 = decoders.any { info -> info.profileLevels.any { it.profile == CodecProfileLevel.DolbyVisionProfileDvheDtb } }
        val profile8 = decoders.any { info -> info.profileLevels.any { it.profile == CodecProfileLevel.DolbyVisionProfileDvheSt } }
        Log.i(TAG, "Dolby Vision decoders: profile 7 ${if (profile7) "yes" else "no"}, profile 8 ${if (profile8) "yes" else "no"}")
        profile7 || !profile8
    }

    private fun convert(format: Format): Format? {
        val codecs = profile7Codecs(format) ?: return null
        if (decodesProfile7) return null
        Log.i(TAG, "Dolby Vision profile 7 ($codecs) plays as profile 8.1: the enhancement layer is left out")
        return format.buildUpon()
            .setCodecs(asProfile8(codecs))
            .setCustomData(Converted(codecs))
            .build()
    }

    companion object {
        /** The codecs string of profile 7 HEVC Dolby Vision video, else null. */
        fun profile7Codecs(format: Format): String? = format.codecs?.takeIf {
            format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION && it.startsWith("dvhe.07.")
        }

        /** "dvhe.07.06" to "dvhe.08.06": the level stays. */
        fun asProfile8(codecs: String) = "dvhe.08." + codecs.removePrefix("dvhe.07.")
    }
}
