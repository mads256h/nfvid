package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.isWithin
import io.github.mads256h.nfvid.browse.removedFolders
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What [LibraryStore] saves comes back the same. */
class LibraryCacheTest {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
    private val base = "http://server.lan/series/Rick%20and%20Morty%20(2013)%20%7Btmdb%3D60625%7D/Season%201/"

    @Test
    fun seasonRoundTrip() {
        val video = DirectoryEntry("Rick and Morty - S01E02 - Lawnmower Dog.mkv", "${base}S01E02.mkv".toHttpUrl())
        val details = SeasonDetails(
            Season(1, base.toHttpUrl(), "${base}poster.jpg".toHttpUrl()),
            listOf(
                Episode(
                    video,
                    Metadata(
                        MediaKind.Episode,
                        title = "Lawnmower Dog",
                        ratings = listOf(Rating("imdb", 8.1, 10.0, 31000)),
                        cast = listOf(CastMember("Justin Roiland", "Rick")),
                        streams = StreamDetails(
                            VideoStream("hevc", 1920, 1080, 1.78, 23.976, null, null, null),
                            listOf(AudioStream("eac3", 6, "eng", null)),
                            listOf("eng"),
                        ),
                        thumb = "${base}S01E02-thumb.jpg".toHttpUrl(),
                    ),
                ),
                // Without metadata: the episode number comes from the file name.
                Episode(DirectoryEntry("Rick and Morty - S01E03.mkv", "${base}S01E03.mkv".toHttpUrl()), null),
            ),
        )

        val text = json.encodeToString(SeasonDetails.serializer(), details)
        val back = json.decodeFromString(SeasonDetails.serializer(), text)

        assertEquals(details, back)
        assertEquals("S01E03", back.episodes[1].code)
        // Empty and null fields are left out.
        assertFalse(text.contains("null"))
        assertFalse(text.contains("genres"))
    }

    @Test
    fun listingRoundTrip() {
        val listing = DirectoryListing(
            base.toHttpUrl(),
            folders = emptyList(),
            videos = listOf(DirectoryEntry("a b.mkv", "${base}a%20b.mkv".toHttpUrl())),
            otherFiles = listOf(DirectoryEntry("tvshow.nfo", "${base}tvshow.nfo".toHttpUrl())),
        )
        val back = json.decodeFromString(
            DirectoryListing.serializer(),
            json.encodeToString(DirectoryListing.serializer(), listing),
        )
        assertEquals(listing, back)
    }

    @Test
    fun syncProgress() {
        val status = SyncStatus()
        assertNull(status.state.value)

        status.add(2)
        // Added while running: one update.
        status.add(1)
        status.done()
        status.done("Alien (1979): HTTP 404")
        assertTrue(status.state.value!!.running)
        status.done()
        assertEquals(SyncStatus.State(3, 3, listOf("Alien (1979): HTTP 404")), status.state.value)

        // Added after it finished: a new count, without the old errors.
        status.add(1)
        assertEquals(SyncStatus.State(0, 1), status.state.value)
    }

    @Test
    fun removedFolders() {
        val movies = "http://server.lan/movies/"
        fun entry(name: String) = DirectoryEntry(name, "$movies${name.replace(" ", "%20")}/".toHttpUrl())
        val alien = entry("Alien (1979) {tmdb=348}")
        val aliens = entry("Aliens (1986) {tmdb=679}")
        val before = DirectoryListing(movies.toHttpUrl(), listOf(alien, aliens), emptyList(), emptyList())
        val after = DirectoryListing(movies.toHttpUrl(), listOf(aliens, entry("Nobody (2021) {tmdb=615457}")), emptyList(), emptyList())

        assertEquals(listOf(alien.url), before.removedFolders(after))
        assertEquals(emptyList<Any>(), after.removedFolders(after))

        // Everything in a removed folder goes too; a folder whose name only starts the same does not.
        assertTrue("${alien.url}poster.jpg".toHttpUrl().isWithin(alien.url))
        assertTrue(alien.url.isWithin(alien.url))
        assertFalse("${movies}Alien%20(1979)%20%7Btmdb%3D348%7D%20extra/".toHttpUrl().isWithin(alien.url))
        assertFalse(aliens.url.isWithin(alien.url))
    }
}
