package io.github.mads256h.nfvid.arr

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Parsing responses from Sonarr 5 / Radarr 7 (trimmed copies of real ones) and grouping the queue. */
class ArrTest {
    private fun resource(name: String) = javaClass.getResource("/arr/$name")!!.readText()

    @Test
    fun seasonPackIsOneDownload() {
        val records = ArrJson.decodeFromString(QueuePage.serializer(), resource("sonarr_queue.json")).records
        assertEquals(4, records.size)
        val downloads = Download.group(ArrKind.Sonarr, records)
        assertEquals(2, downloads.size)

        val pack = downloads.single { it.episodes?.startsWith("Season 14") == true }
        assertEquals("South Park", pack.title)
        assertEquals("Season 14 · 3 episodes", pack.episodes)
        assertEquals("Import blocked", pack.status)
        assertTrue(pack.problem)
        assertEquals(
            listOf(
                "One or more episodes expected in this release were not imported or missing from the release",
                "Episode file already imported at 22.09.2026 13.18.43 (5 files)",
                "Episode file already imported at 22.09.2026 13.18.44 (7 files)",
            ),
            pack.messages,
        )
        assertEquals(1f, pack.progress)
        assertEquals("WEBDL-2160p", pack.quality)
        assertEquals("Transmission", pack.client)
        assertEquals("artworks.thetvdb.com", pack.poster?.host)

        val single = downloads.single { it != pack }
        assertEquals("S05E01 · It Hits the Fan", single.episodes)
        assertEquals("Downloading", single.status)
        assertFalse(single.problem)
        assertEquals(0.75f, single.progress, 0.001f)
        assertEquals(1.days + 2.hours + 3.minutes + 4.seconds, single.timeLeft)
    }

    @Test
    fun movieLookup() {
        val array = ArrJson.parseToJsonElement(resource("radarr_lookup.json")).jsonArray
        val results = array.map {
            SearchResult.of(ArrKind.Radarr, it as JsonObject, ArrJson.decodeFromJsonElement(LookupItem.serializer(), it))
        }
        val alien = results[0]
        assertEquals("Alien (1979)", alien.displayTitle)
        assertTrue(alien.inArr)
        assertTrue(alien.downloaded)
        assertEquals(348, alien.tmdbId)
        // TMDB originals are asked for at 500 px.
        assertTrue(alien.poster.toString(), alien.poster.toString().startsWith("https://image.tmdb.org/t/p/w500/"))
        val romulus = results[1]
        assertFalse(romulus.inArr)
        assertFalse(romulus.downloaded)
        // The JSON sent back when adding is the lookup object itself.
        assertEquals(array[1], romulus.json)
    }

    @Test
    fun statusesAndTimes() {
        assertEquals("Queued", Download.statusLabel("queued", "downloading"))
        assertEquals("Waiting to import", Download.statusLabel("completed", "importPending"))
        assertEquals("Download client unavailable", Download.statusLabel("downloadClientUnavailable", null))
        assertEquals(1.hours + 23.minutes + 45.seconds, Download.parseTimeLeft("01:23:45"))
        assertNull(Download.parseTimeLeft("soon"))
        assertEquals("Seasons 1–2 · 2 episodes", Download.episodes(listOf(QueueEpisode(2, 1), QueueEpisode(1, 3))))
        assertEquals(
            listOf("Download failed", "a.mkv: Not a sample"),
            Download.messageLines(
                listOf("Download failed"),
                listOf(StatusMessage("a.mkv", listOf("Not a sample")), StatusMessage("b.mkv")),
            ),
        )
    }
}
