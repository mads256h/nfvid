package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeContentTest {
    private fun folder(base: String, name: String) =
        LibraryFolder.parse(DirectoryEntry(name, "$base${name.replace(" ", "%20")}/".toHttpUrl()))!!

    @Test
    fun combinesSourcesSplitsAndSorts() {
        val movies = "http://server.lan/movies/"
        val series = "http://server.lan/series/"
        val fightClub = folder(movies, "Fight Club (1999) {tmdb=550}")
        val alien = folder(movies, "Alien (1979) {tmdb=348}")
        val planetEarth = folder(series, "Planet Earth (2006) {tmdb=1044}")
        val rick = folder(series, "Rick and Morty (2013) {tmdb=60625}")
        val unknown = folder(series, "Broken (2000) {tmdb=1}")
        val seriesFolders = setOf(planetEarth, rick)

        val content = HomeContent.of(
            // The movies are reachable from two sources (e.g. a parent folder too).
            listOf(listOf(fightClub, alien), listOf(rick, planetEarth, unknown), listOf(alien)),
            isSeries = { if (it == unknown) null else it in seriesFolders },
        )

        assertEquals(listOf(alien, unknown, fightClub), content.movies)
        assertEquals(listOf(planetEarth, rick), content.series)
    }
}
