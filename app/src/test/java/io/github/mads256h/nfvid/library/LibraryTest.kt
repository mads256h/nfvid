package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryTest {
    private val base = "http://server.lan/movies/".toHttpUrl()

    private fun entry(name: String, folder: Boolean = false) =
        DirectoryEntry(name, base.newBuilder().addPathSegment(name).apply { if (folder) addPathSegment("") }.build())

    @Test
    fun folderNames() {
        val fightClub = LibraryFolder.parse(entry("Fight Club (1999) {tmdb=550}", folder = true))!!
        assertEquals("Fight Club", fightClub.title)
        assertEquals(1999, fightClub.year)
        assertEquals("550", fightClub.tmdbId)
        assertEquals("Fight Club (1999)", fightClub.displayTitle)

        val madMax = LibraryFolder.parse(entry("Mad Max - Fury Road (2015) {tmdb-76341} {imdb-tt1392190}", true))!!
        assertEquals("Mad Max - Fury Road", madMax.title)
        assertEquals(mapOf("tmdb" to "76341", "imdb" to "tt1392190"), madMax.ids)

        val noYear = LibraryFolder.parse(entry("Planet Earth [tvdbid-79257]", true))!!
        assertEquals("Planet Earth", noYear.title)
        assertNull(noYear.year)
        assertEquals("79257", noYear.ids["tvdb"])

        assertNull(LibraryFolder.parse(entry("radarr", true)))
    }

    @Test
    fun libraryDetection() {
        fun listing(vararg folders: String) = DirectoryListing(base, folders.map { entry(it, true) }, emptyList(), emptyList())
        assertEquals(2, LibraryFolder.libraryOf(listing("A (2000) {tmdb=1}", "B (2001) {tmdb=2}", "extras"))?.size)
        assertNull(LibraryFolder.libraryOf(listing("movies", "series", "C (2002) {tmdb=3}")))
        assertNull(LibraryFolder.libraryOf(listing()))
    }

    @Test
    fun movieNfo() {
        val movie = NfoParser.parse(
            """
            <?xml version="1.0" encoding="utf-8" standalone="yes"?>
            <movie>
              <title>Alien</title>
              <ratings>
                <rating name="imdb" max="10" default="true"><value>8.5</value></rating>
                <rating name="tomatometerallcritics" max="100"><value>93</value></rating>
              </ratings>
              <rating>8.2</rating>
              <tagline />
              <plot>In space no one can hear you scream.</plot>
              <runtime>117</runtime>
              <uniqueid type="tmdb" default="true">348</uniqueid>
              <uniqueid type="imdb">tt0078748</uniqueid>
              <genre>Horror</genre>
              <genre>Science Fiction</genre>
              <director>Ridley Scott</director>
              <set tmdbcolid="8091"><name>Alien Collection</name><overview /></set>
              <premiered>1979-05-25</premiered>
              <year>1979</year>
              <fileinfo><streamdetails><video><codec>HEVC</codec></video></streamdetails></fileinfo>
            </movie>
            """.trimIndent(),
        )!!
        assertEquals(MediaKind.Movie, movie.kind)
        assertEquals("Alien", movie.title)
        assertEquals(1979, movie.year)
        assertEquals(8.5, movie.rating!!, 0.001)
        assertNull(movie.tagline)
        assertEquals(117, movie.runtimeMinutes)
        assertEquals(listOf("Horror", "Science Fiction"), movie.genres)
        assertEquals(listOf("Ridley Scott"), movie.directors)
        assertEquals(MovieCollection("Alien Collection", "8091"), movie.collection)
        assertEquals(mapOf("tmdb" to "348", "imdb" to "tt0078748"), movie.ids)
    }

    @Test
    fun nfoDetails() {
        val movie = NfoParser.parse(
            """
            <movie>
              <title>Fight Club</title>
              <ratings>
                <rating name="themoviedb" max="10"><value>8.438</value><votes>33568</votes></rating>
                <rating name="imdb" max="10" default="true"><value>8.8</value><votes>2689444</votes></rating>
              </ratings>
              <country>United States</country>
              <credits>Jim Uhls</credits>
              <fileinfo><streamdetails>
                <video><codec>hevc</codec><width>3840</width><height>2160</height><aspect>1.7777778</aspect>
                  <framerate>23,976</framerate><bitrate>66102690</bitrate><hdrtype>hdr10</hdrtype></video>
                <audio><codec>DTS-HD MA</codec><channels>6</channels><language>eng</language><bitrate>1779107</bitrate></audio>
                <audio><codec>flac</codec><channels>2</channels></audio>
                <subtitle><language>eng</language></subtitle>
                <subtitle><language>ara</language></subtitle>
              </streamdetails></fileinfo>
              <actor><name>Edward Norton</name><role>Narrator</role></actor>
              <actor><name>Brad Pitt</name></actor>
            </movie>
            """.trimIndent(),
        )!!
        // The default rating first.
        assertEquals(listOf("imdb", "themoviedb"), movie.ratings.map { it.source })
        assertEquals(Rating("imdb", 8.8, 10.0, 2689444), movie.ratings[0])
        assertEquals(listOf("United States"), movie.countries)
        assertEquals(listOf("Jim Uhls"), movie.writers)
        assertEquals(listOf(CastMember("Edward Norton", "Narrator"), CastMember("Brad Pitt", null)), movie.cast)
        val streams = movie.streams!!
        assertEquals(23.976, streams.video!!.frameRate!!, 0.0001)
        assertEquals(3840, streams.video.width)
        assertEquals("hdr10", streams.video.hdrType)
        assertEquals(AudioStream("DTS-HD MA", 6, "eng", 1779107), streams.audio[0])
        assertEquals(AudioStream("flac", 2, null, null), streams.audio[1])
        assertEquals(listOf("eng", "ara"), streams.subtitles)
        assertEquals("4K HDR10", movie.videoFormat)
    }

    @Test
    fun seriesAndEpisodeNfo() {
        val show = NfoParser.parse(
            "<tvshow><title>Breaking Bad</title><rating>9.5</rating><premiered>2008-01-20</premiered>" +
                "<uniqueid type=\"tvdb\" default=\"true\">81189</uniqueid><uniqueid type=\"tmdb\">1396</uniqueid></tvshow>",
        )!!
        assertEquals(MediaKind.Series, show.kind)
        assertEquals(2008, show.year)
        assertEquals(9.5, show.rating!!, 0.001)
        assertEquals("1396", show.ids["tmdb"])

        val episode = NfoParser.parse(
            "<episodedetails><title>Pilot</title><season>1</season><episode>1</episode><aired>2008-01-20</aired></episodedetails>",
        )!!
        assertEquals(MediaKind.Episode, episode.kind)
        assertEquals(1, episode.season)
        assertEquals(1, episode.episode)
        assertEquals("2008-01-20", episode.premiered)

        assertNull(NfoParser.parse("<html><body>Not found</body></html>"))
    }

    @Test
    fun fillFrom() {
        val nfo = Metadata(MediaKind.Movie, title = "Alien", ids = mapOf("tmdb" to "348"))
        val other = Metadata(MediaKind.Movie, title = "ignored", plot = "plot", ids = mapOf("tmdb" to "x", "imdb" to "tt1"))
        val merged = nfo.fillFrom(other)
        assertEquals("Alien", merged.title)
        assertEquals("plot", merged.plot)
        assertEquals(mapOf("tmdb" to "348", "imdb" to "tt1"), merged.ids)
    }

    @Test
    fun artwork() {
        val listing = DirectoryListing(
            base,
            folders = emptyList(),
            videos = listOf(entry("Alien (1979).mkv")),
            otherFiles = listOf(
                entry("Alien (1979).nfo"),
                entry("Alien (1979)-fanart.jpg"),
                entry("other.nfo"),
                entry("poster.jpg"),
            ),
        )
        assertEquals("Alien (1979).nfo", Artwork.nfoFile(listing)?.name)
        assertEquals(entry("poster.jpg").url, Artwork.find(listing, Artwork.POSTER))
        assertEquals(entry("Alien (1979)-fanart.jpg").url, Artwork.find(listing, Artwork.FANART))

        val show = listing.copy(videos = emptyList(), otherFiles = listOf(entry("tvshow.nfo"), entry("season01-poster.jpg")))
        assertEquals("tvshow.nfo", Artwork.nfoFile(show)?.name)
        assertNull(Artwork.find(show, Artwork.POSTER))
    }

    @Test
    fun seasons() {
        val show = DirectoryListing(
            base,
            folders = listOf(entry("Season 10", true), entry("Season 2", true), entry("Specials", true), entry("extras-x", true)),
            videos = emptyList(),
            otherFiles = listOf(entry("season02-poster.jpg"), entry("season-specials-poster.jpg"), entry("tvshow.nfo")),
        )
        val seasons = Season.of(show)
        assertEquals(listOf("Season 2", "Season 10", "Specials"), seasons.map { it.name })
        assertEquals(entry("season02-poster.jpg").url, seasons[0].poster)
        assertNull(seasons[1].poster)
        assertEquals(entry("season-specials-poster.jpg").url, seasons[2].poster)

        val flat = show.copy(folders = emptyList(), videos = listOf(entry("Show - S01E01.mkv")))
        assertEquals(listOf(Season(null, base, null)), Season.of(flat))
    }

    @Test
    fun episodes() {
        val named = Episode(entry("The Expanse - S01E02 - The Big Empty.mkv"), null)
        assertEquals("The Big Empty", named.title)
        assertEquals("S01E02", named.code)

        val withNfo = Episode(
            entry("x.mkv"),
            Metadata(MediaKind.Episode, title = "Dulcinea", season = 1, episode = 1, premiered = "2015-12-14", durationSeconds = 2722),
        )
        assertEquals("Dulcinea", withNfo.title)
        assertEquals("S01E01", withNfo.code)
        assertEquals("x", Episode(entry("x.mkv"), null).title)

        val second =
            Episode(entry("y.mkv"), Metadata(MediaKind.Episode, season = 1, episode = 2, premiered = "2015-12-21", durationSeconds = 2600))
        val details = SeasonDetails(Season(1, base, null), listOf(second, withNfo).sortedWith(SeasonDetails.ORDER))
        assertEquals(listOf("S01E01", "S01E02"), details.episodes.map { it.code })
        assertEquals("2015-12-14", details.firstAired)
        assertEquals("2015-12-21", details.lastAired)
        assertEquals(5322, details.totalSeconds)
    }

    @Test
    fun videoFormat() {
        fun format(width: Int, height: Int, hdr: String) = NfoParser.parse(
            "<episodedetails><fileinfo><streamdetails><video><width>$width</width><height>$height</height>" +
                "<hdrtype>$hdr</hdrtype><durationinseconds>2722</durationinseconds></video></streamdetails></fileinfo></episodedetails>",
        )!!
        assertEquals("4K HDR10", format(3840, 2160, "hdr10").videoFormat)
        assertEquals("4K Dolby Vision", format(3840, 1600, "DolbyVision").videoFormat)
        assertEquals("1080p", format(1920, 1080, "").videoFormat)
        assertEquals(2722, format(1920, 1080, "").durationSeconds)
    }

    @Test
    fun collections() {
        val names = listOf(
            "Aliens (1986) {tmdb=679}",
            "Alien (1979) {tmdb=348}",
            "Fight Club (1999) {tmdb=550}",
            "Mad Max - Fury Road (2015) {tmdb=76341}",
            "The Two Towers (2002) {tmdb=121}",
            "The Fellowship of the Ring (2001) {tmdb=120}",
        )
        val folders = names.map { LibraryFolder.parse(entry(it, folder = true))!! }
        val alien = MovieCollection("Alien Collection", "8091")
        val rings = MovieCollection("The Lord of the Rings Collection", null)
        val collections = mapOf(
            "Alien" to alien,
            "Aliens" to alien,
            "Mad Max - Fury Road" to MovieCollection("Mad Max Collection", "8945"),
            "The Two Towers" to rings,
            "The Fellowship of the Ring" to rings,
        )
        val entries = LibraryEntry.grouped(folders, { collections[it.title] }, { it.year })
        assertEquals(
            listOf("Alien Collection", "Fight Club", "Mad Max - Fury Road", "The Lord of the Rings Collection"),
            entries.map { it.sortName },
        )
        val alienGroup = entries[0] as LibraryEntry.Group
        assertEquals(listOf("Alien", "Aliens"), alienGroup.folders.map { it.title })
        assertEquals("collection:8091", alienGroup.key)
        assertEquals(listOf("The Fellowship of the Ring", "The Two Towers"), (entries[3] as LibraryEntry.Group).folders.map { it.title })
        assertEquals("collection:The Lord of the Rings Collection", entries[3].key)
    }
}
