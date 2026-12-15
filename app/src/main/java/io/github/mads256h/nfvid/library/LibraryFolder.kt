@file:UseSerializers(HttpUrlSerializer::class)

package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.HttpUrlSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import okhttp3.HttpUrl

/**
 * A movie or series folder as Radarr / Sonarr (or Plex / Jellyfin naming)
 * create them: "Fight Club (1999) {tmdb=550}". The title, year and ids come
 * from the name alone, so the grid can show them before any metadata loads.
 */
@Serializable
data class LibraryFolder(
    val url: HttpUrl,
    val title: String,
    val year: Int?,
    /** Ids by lower-case provider ("tmdb", "tvdb", "imdb"). */
    val ids: Map<String, String>,
) {
    val tmdbId: String? get() = ids["tmdb"]

    /** "Fight Club (1999)" */
    val displayTitle: String get() = if (year != null) "$title ($year)" else title

    companion object {
        // {tmdb=550}, {tmdb-550}, {imdb-tt0137523}, [tmdbid-550], [tvdbid=81189]
        private val ID_TAG = Regex("""[{\[](tmdb|tvdb|imdb)(?:id)?[-=]([^}\]\s]+)[}\]]""", RegexOption.IGNORE_CASE)
        private val YEAR = Regex("""\s*\((\d{4})\)\s*$""")

        /** The folder's title and ids, or null if its name has no id tag. */
        fun parse(entry: DirectoryEntry): LibraryFolder? {
            val tags = ID_TAG.findAll(entry.name).toList()
            if (tags.isEmpty()) return null
            val ids = tags.associate { it.groupValues[1].lowercase() to it.groupValues[2] }
            val rest = entry.name.substring(0, tags.first().range.first).trim()
            val year = YEAR.find(rest)
            return LibraryFolder(
                url = entry.url,
                title = (if (year != null) rest.substring(0, year.range.first) else rest).trim().ifEmpty { entry.name },
                year = year?.groupValues?.get(1)?.toInt(),
                ids = ids,
            )
        }

        /**
         * The listing's library folders, if it is a library: a folder whose
         * subfolders (most of them) carry id tags. Null otherwise.
         */
        fun libraryOf(listing: DirectoryListing): List<LibraryFolder>? {
            if (listing.folders.isEmpty()) return null
            val parsed = listing.folders.mapNotNull(::parse)
            return parsed.takeIf { it.size * 2 > listing.folders.size }
        }
    }
}
