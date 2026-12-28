package io.github.mads256h.nfvid.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurroundEncodingTest {
    private fun pcm(channels: Int, encoding: Int = C.ENCODING_PCM_16BIT) = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setChannelCount(channels)
        .setSampleRate(48_000)
        .setPcmEncoding(encoding)
        .build()

    @Test
    fun encodesOnlySurroundPcm() {
        assertTrue(SurroundEncoding.shouldEncode(pcm(6)))
        assertTrue(SurroundEncoding.shouldEncode(pcm(8, C.ENCODING_PCM_FLOAT)))
        assertFalse(SurroundEncoding.shouldEncode(pcm(2)))
        assertFalse(SurroundEncoding.shouldEncode(pcm(6, C.ENCODING_PCM_24BIT)))
        val ac3 = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).build()
        assertFalse(SurroundEncoding.shouldEncode(ac3))
    }

    @Test
    fun frameTimesFollowTheSamplesAndTheEncoderDelay() {
        // AC-3: 1536 samples a frame (32 ms at 48 kHz), 256 samples (5.33 ms) of delay; rounded toward zero.
        assertEquals(9_994_667L, SurroundEncoding.framePresentationTimeUs(10_000_000, 0, 1536, 256, 48_000))
        assertEquals(10_026_666L, SurroundEncoding.framePresentationTimeUs(10_000_000, 1, 1536, 256, 48_000))
        assertEquals(13_194_666L, SurroundEncoding.framePresentationTimeUs(10_000_000, 100, 1536, 256, 48_000))
    }
}
