package io.github.mads256h.nfvid.player

import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDescriptionsTest {
    @Test
    fun totalLengthFromContentRange() {
        val headers = mapOf("content-range" to listOf("bytes 0-1023/46029918926"), "content-length" to listOf("1024"))
        assertEquals(46029918926L, MediaDescriptions.totalLength(headers, 0))
    }

    @Test
    fun totalLengthFromContentLengthOnlyAtStart() {
        val headers = mapOf("Content-Length" to listOf("816888111"))
        assertEquals(816888111L, MediaDescriptions.totalLength(headers, 0))
        assertNull(MediaDescriptions.totalLength(headers, 5000))
    }

    @Test
    fun totalLengthUnknown() {
        assertNull(MediaDescriptions.totalLength(mapOf("content-range" to listOf("bytes 0-1023/*")), 0))
        assertNull(MediaDescriptions.totalLength(emptyMap(), 0))
    }

    @Test
    fun dolbyVisionVideo() {
        val format = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
            .setCodecs("dvhe.08.06")
            .setWidth(3840)
            .setHeight(2160)
            .setFrameRate(23.976f)
            .build()
        assertEquals("Dolby Vision 8.6 3840x2160 23.976 fps", MediaDescriptions.video(format))
    }

    @Test
    fun hdr10AndSdrVideo() {
        val hdr10 = Format.Builder()
            .setSampleMimeType(MimeTypes.VIDEO_H265)
            .setColorInfo(ColorInfo.Builder().setColorTransfer(C.COLOR_TRANSFER_ST2084).build())
            .setWidth(3840)
            .setHeight(2160)
            .setFrameRate(24f)
            .build()
        assertEquals("HEVC HDR10 3840x2160 24 fps", MediaDescriptions.video(hdr10))
        val sdr = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setWidth(1920).setHeight(1080).build()
        assertEquals("H.264 SDR 1920x1080", MediaDescriptions.video(sdr))
    }

    @Test
    fun passthroughCapable() {
        assertTrue(MediaDescriptions.isPassthroughCapable(MimeTypes.AUDIO_TRUEHD))
        assertTrue(MediaDescriptions.isPassthroughCapable(MimeTypes.AUDIO_E_AC3))
        assertFalse(MediaDescriptions.isPassthroughCapable(MimeTypes.AUDIO_AAC))
    }

    @Test
    fun encodings() {
        assertEquals("TrueHD", MediaDescriptions.encoding(C.ENCODING_DOLBY_TRUEHD))
        assertEquals("PCM 16-bit", MediaDescriptions.encoding(C.ENCODING_PCM_16BIT))
    }
}
