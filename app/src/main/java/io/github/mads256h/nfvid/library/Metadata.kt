package io.github.mads256h.nfvid.library

import okhttp3.HttpUrl

enum class MediaKind { Movie, Series, Episode }

/** A movie collection, e.g. "Alien Collection" (TMDB collection id). */
data class MovieCollection(val name: String, val tmdbId: String?)

/**
 * What is known about a movie, series or episode. Every field is optional:
 * a [MetadataSource] fills what it knows, and [fillFrom] lets another source
 * (e.g. TMDB) complete it later.
 */
data class Metadata(
    val kind: MediaKind,
    val title: String? = null,
    val originalTitle: String? = null,
    val year: Int? = null,
    val plot: String? = null,
    val tagline: String? = null,
    /** Out of 10. */
    val rating: Double? = null,
    val runtimeMinutes: Int? = null,
    val genres: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val studios: List<String> = emptyList(),
    val certification: String? = null,
    /** ISO date, "1999-10-15". */
    val premiered: String? = null,
    /** ISO date the series ended. */
    val endDate: String? = null,
    /** "Ended", "Continuing", ... */
    val status: String? = null,
    /** Of the video file, from its file info. */
    val durationSeconds: Int? = null,
    /** "4K HDR10", "1080p", from the file info. */
    val videoFormat: String? = null,
    val collection: MovieCollection? = null,
    /** Ids by lower-case provider ("tmdb", "tvdb", "imdb", ...). */
    val ids: Map<String, String> = emptyMap(),
    val season: Int? = null,
    val episode: Int? = null,
    val poster: HttpUrl? = null,
    val fanart: HttpUrl? = null,
    /** Episode still. */
    val thumb: HttpUrl? = null,
) {
    /** This metadata, with its missing fields taken from [other]. */
    fun fillFrom(other: Metadata): Metadata = copy(
        title = title ?: other.title,
        originalTitle = originalTitle ?: other.originalTitle,
        year = year ?: other.year,
        plot = plot ?: other.plot,
        tagline = tagline ?: other.tagline,
        rating = rating ?: other.rating,
        runtimeMinutes = runtimeMinutes ?: other.runtimeMinutes,
        genres = genres.ifEmpty { other.genres },
        directors = directors.ifEmpty { other.directors },
        studios = studios.ifEmpty { other.studios },
        certification = certification ?: other.certification,
        premiered = premiered ?: other.premiered,
        endDate = endDate ?: other.endDate,
        status = status ?: other.status,
        durationSeconds = durationSeconds ?: other.durationSeconds,
        videoFormat = videoFormat ?: other.videoFormat,
        collection = collection ?: other.collection,
        ids = other.ids + ids,
        season = season ?: other.season,
        episode = episode ?: other.episode,
        poster = poster ?: other.poster,
        fanart = fanart ?: other.fanart,
        thumb = thumb ?: other.thumb,
    )
}
