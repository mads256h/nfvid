package io.github.mads256h.nfvid.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import io.github.mads256h.nfvid.data.Languages
import java.util.Locale

/** Human-readable descriptions of formats and encodings for the stats panel and logs. */
@OptIn(UnstableApi::class)
object MediaDescriptions {
    /** Compressed audio formats that can be sent to an AVR/TV undecoded. */
    private val PASSTHROUGH_MIME_TYPES = setOf(
        MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC, MimeTypes.AUDIO_AC4,
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_EXPRESS, MimeTypes.AUDIO_DTS_UHD_P2,
        MimeTypes.AUDIO_TRUEHD,
    )

    fun isPassthroughCapable(mimeType: String?) = mimeType in PASSTHROUGH_MIME_TYPES

    /** Decoders from the FFmpeg extension (nextlib) are named "ffmpeg<version>-<codec>". */
    fun isSoftwareDecoder(decoderName: String) = decoderName.startsWith("ffmpeg")

    fun codecName(mimeType: String?): String = when (mimeType) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "HEVC"
        MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
        MimeTypes.VIDEO_VC1 -> "VC-1"
        MimeTypes.AUDIO_AC3 -> "AC-3"
        MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
        MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3 Atmos"
        MimeTypes.AUDIO_AC4 -> "AC-4"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
        MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
        MimeTypes.AUDIO_DTS_UHD_P2 -> "DTS:X"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_VORBIS -> "Vorbis"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_RAW -> "PCM"
        MimeTypes.APPLICATION_PGS -> "PGS"
        MimeTypes.APPLICATION_VOBSUB -> "VobSub"
        MimeTypes.APPLICATION_DVBSUBS -> "DVB"
        MimeTypes.APPLICATION_SUBRIP -> "SRT"
        MimeTypes.TEXT_SSA -> "SSA"
        MimeTypes.TEXT_VTT -> "WebVTT"
        MimeTypes.APPLICATION_TTML -> "TTML"
        null -> "unknown"
        else -> mimeType
    }

    /** "Dolby Vision 8.6", "Dolby Vision 7.6 as 8.1" (see [DolbyVisionProfile7]), "HDR10", "HLG" or "SDR". */
    @OptIn(UnstableApi::class)
    fun dynamicRange(format: Format): String {
        if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) {
            val converted = format.customData as? DolbyVisionProfile7.Converted
            val codecs = converted?.codecs ?: format.codecs
            val profile = codecs?.split('.')?.drop(1)?.joinToString(".") { it.trimStart('0').ifEmpty { "0" } }
            if (profile.isNullOrEmpty()) return "Dolby Vision"
            return if (converted != null) "Dolby Vision $profile as 8.1" else "Dolby Vision $profile"
        }
        return when (format.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> "HDR10"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> "SDR"
        }
    }

    /** "HEVC HDR10 3840x2160 23.976 fps" or "Dolby Vision 8.6 3840x2160 23.976 fps". */
    fun video(format: Format): String = buildString {
        if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) {
            append(dynamicRange(format))
        } else {
            append(codecName(format.sampleMimeType)).append(' ').append(dynamicRange(format))
        }
        if (format.width > 0) append(' ').append(format.width).append('x').append(format.height)
        if (format.frameRate > 0) append(' ').append(fps(format.frameRate)).append(" fps")
    }

    /** "TrueHD 8 ch 48 kHz (TrueHD Atmos 7.1)". */
    fun audio(format: Format): String = buildString {
        append(codecName(format.sampleMimeType))
        if (format.channelCount > 0) append(' ').append(format.channelCount).append(" ch")
        if (format.sampleRate > 0) append(' ').append(format.sampleRate / 1000).append(" kHz")
        format.labels.firstOrNull()?.value?.let { append(" (").append(it).append(')') }
    }

    fun encoding(encoding: Int): String = when (encoding) {
        C.ENCODING_PCM_8BIT -> "PCM 8-bit"
        C.ENCODING_PCM_16BIT -> "PCM 16-bit"
        C.ENCODING_PCM_24BIT -> "PCM 24-bit"
        C.ENCODING_PCM_32BIT -> "PCM 32-bit"
        C.ENCODING_PCM_FLOAT -> "PCM float"
        C.ENCODING_AC3 -> "AC-3"
        C.ENCODING_E_AC3 -> "E-AC-3"
        C.ENCODING_E_AC3_JOC -> "E-AC-3 Atmos"
        C.ENCODING_AC4 -> "AC-4"
        C.ENCODING_DTS -> "DTS"
        C.ENCODING_DTS_HD -> "DTS-HD"
        C.ENCODING_DTS_UHD_P2 -> "DTS:X"
        C.ENCODING_DOLBY_TRUEHD -> "TrueHD"
        else -> "encoding $encoding"
    }

    fun fps(rate: Float): String = String.format(Locale.ROOT, "%.3f", rate).trimEnd('0').trimEnd('.')

    fun mbps(bitsPerSecond: Long): String = String.format(Locale.ROOT, "%.1f Mbit/s", bitsPerSecond / 1_000_000.0)

    /**
     * The total size of the resource from HTTP response headers: the part after
     * `/` in `Content-Range`, or `Content-Length` for a response that starts at
     * byte 0. Header names are matched case-insensitively.
     */
    fun totalLength(headers: Map<String, List<String>>, requestPosition: Long): Long? {
        fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        header("Content-Range")?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.let { return it }
        if (requestPosition == 0L) return header("Content-Length")?.trim()?.toLongOrNull()
        return null
    }

    /**
     * A track for the player's track menu, e.g. "English · DTS-HD 5.1 · Commentary"
     * or "Danish · PGS · Forced".
     */
    fun trackLabel(format: Format, trackType: Int): String {
        val parts = mutableListOf(format.language?.let(Languages::name) ?: "Unknown language")
        when (trackType) {
            C.TRACK_TYPE_AUDIO -> parts += codecName(format.sampleMimeType) +
                (channelLayout(format.channelCount)?.let { " $it" } ?: "")

            // Subtitles are converted while extracting; codecs keeps the original format.
            C.TRACK_TYPE_TEXT -> parts += codecName(
                if (format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) format.codecs else format.sampleMimeType,
            )
        }
        if (format.selectionFlags and C.SELECTION_FLAG_FORCED != 0) parts += "Forced"
        if (format.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0) parts += "SDH"
        if (format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0) parts += "Commentary"
        format.labels.firstOrNull()?.value?.takeIf { it !in parts }?.let { parts += it }
        return parts.joinToString(" · ")
    }

    private fun channelLayout(channels: Int): String? = when (channels) {
        Format.NO_VALUE, 0 -> null
        1 -> "mono"
        2 -> "stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$channels ch"
    }
}
