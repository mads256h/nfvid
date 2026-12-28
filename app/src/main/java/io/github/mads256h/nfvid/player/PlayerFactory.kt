package io.github.mads256h.nfvid.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Flags
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import okhttp3.OkHttpClient

private const val TAG = "nfvid.Player"

/**
 * Creates the ExoPlayer used for all playback: hardware (MediaCodec) video
 * decoders first, FFmpeg software decoders (nextlib) only for formats no
 * MediaCodec decoder supports, media loaded through the app's shared
 * [httpClient]. [brightness] brightens Dolby Vision video; [surround] decides
 * whether DTS is passed through, decoded or converted to Dolby Digital;
 * [profile7] plays Dolby Vision profile 7 as 8.1.
 */
@OptIn(UnstableApi::class)
fun createPlayer(
    context: Context,
    httpClient: OkHttpClient,
    brightness: DolbyVisionBrightness,
    transfers: TransferMonitor,
    surround: SurroundEncoding,
    profile7: DolbyVisionProfile7,
): ExoPlayer {
    // Media3 1.12 releases AudioTracks without flushing them, relying on the
    // platform to flush the HAL stream. The TV's audio HAL doesn't: after a
    // seek, passthrough output (re-encoded AC-3) stalled, writes timed out
    // and the picture froze, until the TV was restarted.
    Flags.disableFlag(Flags.FLAG_SKIP_AUDIO_TRACK_FLUSH_BEFORE_RELEASE)
    val renderers = object : NextRenderersFactory(context) {
        override fun getCodecAdapterFactory() = brightness.wrap(super.getCodecAdapterFactory())

        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean) =
            SurroundEncodingAudioSink(
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                    .setAudioTrackBufferSizeProvider(
                        // Media3 makes the DTS-HD passthrough buffer 4x as long (1 s at
                        // the format's maximum rate) for DTS Express streams. With
                        // tunneled playback on the test TV that buffer underran for
                        // 3-4 s after every start and seek (picture still, no sound);
                        // the normal 250 ms starts at once.
                        DefaultAudioTrackBufferSizeProvider.Builder()
                            .setDtshdBufferMultiplicationFactor(1)
                            .build(),
                    )
                    .build(),
                surround,
            )
    }
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        .setEnableDecoderFallback(false)
        .setMediaCodecSelector(HardwareVideoCodecSelector)
    val mediaSources = DefaultMediaSourceFactory(
        BufferedDataSource.Factory(OkHttpDataSource.Factory(httpClient).setTransferListener(transfers), transfers),
        profile7.wrap(MatroskaZlib.wrap(DefaultExtractorsFactory())),
    )
    val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
    return ExoPlayer.Builder(context, renderers, mediaSources)
        .setAudioAttributes(audioAttributes, true) // and handle audio focus
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(30_000)
        .build()
        .apply {
            // Seek to the nearest keyframe: exact seeks in 4K remuxes mean
            // decoding up to several seconds of frames that are thrown away.
            setSeekParameters(SeekParameters.CLOSEST_SYNC)
        }
}

/**
 * Offers only hardware-accelerated MediaCodec decoders for video, so the
 * platform's software decoders are never used: formats without a hardware
 * decoder go to the FFmpeg renderer, which the diagnostics report. Audio
 * decoders are all software and are left as they are (passthrough bypasses
 * them anyway).
 */
@OptIn(UnstableApi::class)
private object HardwareVideoCodecSelector : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> {
        val all = MediaCodecUtil.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        if (!MimeTypes.isVideo(mimeType)) return all
        val hardware = all.filter { it.hardwareAccelerated }
        if (hardware.size != all.size) {
            Log.i(TAG, "Ignoring software decoders for $mimeType: ${all.filterNot { it.hardwareAccelerated }.map { it.name }}")
        }
        if (hardware.isEmpty()) Log.w(TAG, "No hardware decoder for $mimeType")
        return hardware
    }
}
