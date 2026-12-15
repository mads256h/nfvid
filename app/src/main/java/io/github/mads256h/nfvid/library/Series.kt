@file:UseSerializers(HttpUrlSerializer::class)

package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.HttpUrlSerializer
import io.github.mads256h.nfvid.browse.NaturalOrder
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers
import okhttp3.HttpUrl

/** One season folder of a series ("Season 1", "Specials" = season 0). */
@Serializable
data class Season(
    /** 0 for specials; null when the episodes lie directly in the series folder. */
    val number: Int?,
    val url: HttpUrl,
    val poster: HttpUrl?,
) {
    val name: String
        get() = when (number) {
            null -> "Episodes"
            0 -> "Specials"
            else -> "Season $number"
        }

    companion object {
        private val SEASON_FOLDER = Regex("""^(?:season|series|staffel|saison|s)\s*(\d+)$""", RegexOption.IGNORE_CASE)
        private val SPECIALS = Regex("""^(?:specials?|extras)$""", RegexOption.IGNORE_CASE)

        /**
         * The seasons of a series folder, in order with specials last, with
         * their posters ("season01-poster.jpg", "season-specials-poster.jpg").
         * A series without season folders is one [Season] of the folder itself.
         */
        fun of(series: DirectoryListing): List<Season> {
            val seasons = series.folders.mapNotNull { folder ->
                val number = SEASON_FOLDER.find(folder.name)?.groupValues?.get(1)?.toInt()
                    ?: if (SPECIALS.matches(folder.name)) 0 else return@mapNotNull null
                val prefix = if (number == 0) "season-specials" else "season%02d".format(number)
                Season(number, folder.url, Artwork.find(series, listOf("$prefix-poster")))
            }.sortedWith(compareBy({ it.number == 0 }, { it.number }))
            if (seasons.isNotEmpty() || series.videos.isEmpty()) return seasons
            return listOf(Season(null, series.url, null))
        }
    }
}

/** An episode video with its metadata (nfo) and thumbnail, if any. */
@Serializable
data class Episode(
    val video: DirectoryEntry,
    val metadata: Metadata?,
) {
    @Transient
    private val fromName = EPISODE_NAME.find(video.name)

    val season: Int? get() = metadata?.season ?: fromName?.groupValues?.get(1)?.toInt()
    val number: Int? get() = metadata?.episode ?: fromName?.groupValues?.get(2)?.toInt()

    /** "Pilot"; from the file name ("Show - S01E01 - Pilot.mkv") without metadata. */
    val title: String
        get() = metadata?.title
            ?: fromName?.let { video.name.substring(it.range.last + 1).substringBeforeLast('.').trim(' ', '-', '.') }
                ?.ifEmpty { null }
            ?: video.name.substringBeforeLast('.')

    /** "S01E01" */
    val code: String?
        get() {
            val e = number ?: return null
            return if (season != null) "S%02dE%02d".format(season, e) else "E%02d".format(e)
        }

    private companion object {
        val EPISODE_NAME = Regex("""[Ss](\d{1,3})[ ._-]?[Ee](\d{1,4})""")
    }
}

/** A season's episodes and what they add up to. */
@Serializable
data class SeasonDetails(val season: Season, val episodes: List<Episode>) {
    /** Air dates of the first and last episode (ISO), if known. */
    val firstAired: String? get() = episodes.mapNotNull { it.metadata?.premiered }.minOrNull()
    val lastAired: String? get() = episodes.mapNotNull { it.metadata?.premiered }.maxOrNull()

    /** Sum of the episodes' durations, if all are known. */
    val totalSeconds: Int?
        get() = episodes.map { it.metadata?.durationSeconds ?: return null }.sum().takeIf { it > 0 }

    /** The video formats of the episodes, most common first: "4K HDR10". */
    val videoFormats: List<String>
        get() = episodes.mapNotNull { it.metadata?.videoFormat }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }

    companion object {
        /** Episodes in order: by season / episode number, else by file name. */
        val ORDER: Comparator<Episode> = compareBy<Episode>({ it.season ?: Int.MAX_VALUE }, { it.number ?: Int.MAX_VALUE })
            .thenComparing({ it.video.name }, NaturalOrder)
    }
}
