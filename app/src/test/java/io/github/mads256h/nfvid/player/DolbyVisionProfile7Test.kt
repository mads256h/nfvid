package io.github.mads256h.nfvid.player

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DolbyVisionProfile7Test {
    private fun video(mimeType: String, codecs: String) = Format.Builder().setSampleMimeType(mimeType).setCodecs(codecs).build()

    @Test
    fun findsProfile7AndKeepsItsLevel() {
        val profile7 = video(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.07.06")
        assertEquals("dvhe.07.06", DolbyVisionProfile7.profile7Codecs(profile7))
        assertEquals("dvhe.08.06", DolbyVisionProfile7.asProfile8("dvhe.07.06"))
        assertNull(DolbyVisionProfile7.profile7Codecs(video(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06")))
        assertNull(DolbyVisionProfile7.profile7Codecs(video(MimeTypes.VIDEO_H265, "hvc1.2.4.L153.B0")))
    }

    @Test
    fun statsNameTheConversion() {
        val converted = video(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06").buildUpon()
            .setCustomData(DolbyVisionProfile7.Converted("dvhe.07.06"))
            .build()
        assertEquals("Dolby Vision 7.6 as 8.1", MediaDescriptions.dynamicRange(converted))
        assertEquals("Dolby Vision 8.6", MediaDescriptions.dynamicRange(video(MimeTypes.VIDEO_DOLBY_VISION, "dvhe.08.06")))
    }
}
