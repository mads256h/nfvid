package io.github.mads256h.nfvid.ui

import io.github.mads256h.nfvid.data.WatchState
import io.github.mads256h.nfvid.library.AudioStream
import io.github.mads256h.nfvid.library.CastMember
import io.github.mads256h.nfvid.library.MediaKind
import io.github.mads256h.nfvid.library.Metadata
import io.github.mads256h.nfvid.library.Rating
import io.github.mads256h.nfvid.library.StreamDetails
import io.github.mads256h.nfvid.library.VideoStream
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class InfoSectionsTest {
    @Before
    fun locale() {
        Locale.setDefault(Locale.US)
    }

    @Test
    fun formatting() {
        assertEquals("79.9 GB", formatBytes(79_921_551_475))
        assertEquals("512 B", formatBytes(512))
        assertEquals("66.1 Mbit/s", formatBitrate(66_102_690))
        assertEquals("448 kbit/s", formatBitrate(448_000))
        assertEquals("5.1", channelLayout(6))
        assertEquals("stereo", channelLayout(2))
        assertEquals("HEVC", codecName("hevc"))
        assertEquals("DTS-HD MA", codecName("DTS-HD MA"))
        assertEquals(
            "http://server/movies/Fight Club (1999) {tmdb=550}/a+b.mkv",
            displayUrl("http://server/movies/Fight%20Club%20%281999%29%20%7Btmdb%3D550%7D/a+b.mkv".toHttpUrl()),
        )
        assertEquals("http://server:8080/x", displayUrl("http://server:8080/x".toHttpUrl()))
    }

    @Test
    fun sections() {
        val m = Metadata(
            kind = MediaKind.Movie,
            title = "Fight Club",
            originalTitle = "Fight Club",
            plot = "Soap.",
            ratings = listOf(Rating("imdb", 8.8, 10.0, 2689444), Rating("tomatometerallcritics", 81.0, 100.0, null)),
            runtimeMinutes = 139,
            directors = listOf("David Fincher"),
            cast = listOf(CastMember("Brad Pitt", "Tyler Durden"), CastMember("Extra", null)),
            ids = mapOf("imdb" to "tt0137523"),
        )
        val sections = metadataSections(m, "Fight Club").associateBy { it.title }
        // The original title equals the title: not repeated.
        assertEquals("Soap.", sections.getValue("Overview").text)
        assertEquals(emptyList<Pair<String, String>>(), sections.getValue("Overview").rows)
        assertEquals(listOf("Runtime" to "2 h 19 min"), sections.getValue("Details").rows)
        assertEquals(
            listOf("IMDb" to "8.8 / 10 · 2,689,444 votes", "Rotten Tomatoes" to "81 %"),
            sections.getValue("Ratings").rows,
        )
        assertEquals(listOf("Brad Pitt" to "Tyler Durden", "Extra" to ""), sections.getValue("Cast").rows)
        assertEquals(listOf("IMDb" to "tt0137523"), sections.getValue("IDs").rows)
        assertEquals(listOf("Directed by" to "David Fincher"), sections.getValue("Credits").rows)

        val streams = StreamDetails(
            VideoStream("hevc", 3840, 2160, 1.7777778, 23.976, 66_102_690, "hdr10", "Progressive"),
            listOf(AudioStream("dts", 6, "eng", 1_536_000)),
            listOf("eng", "eng", "ara"),
        )
        val file = fileSections(
            "a.mkv",
            "http://server/a.mkv".toHttpUrl(),
            null,
            streams,
            WatchState(positionMs = 90_000, durationMs = 8_340_000),
        ).associateBy { it.title }
        val fileRows = file.getValue("File").rows.toMap()
        assertEquals("Resume from 1:30 of 2:19:00", fileRows["Playback"])
        assertNull(fileRows["Size"])
        val video = file.getValue("Video").rows.toMap()
        assertEquals("HEVC", video["Codec"])
        assertEquals("3840 × 2160", video["Resolution"])
        assertEquals("HDR10", video["HDR"])
        assertEquals("23.976 fps", video["Frame rate"])
        assertEquals("1.78:1", video["Aspect ratio"])
        assertEquals(listOf("1" to "English · DTS 5.1 · 1.5 Mbit/s"), file.getValue("Audio").rows)
        assertEquals("English (2), Arabic", file.getValue("Subtitles").text)

        assertEquals("Not watched", watchStatus(null))
        assertEquals("Watched", watchStatus(WatchState(watched = true)))
    }
}
