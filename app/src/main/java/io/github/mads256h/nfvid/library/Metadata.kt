@file:UseSerializers(HttpUrlSerializer::class)

package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.HttpUrlSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import okhttp3.HttpUrl

@Serializable
enum class MediaKind { Movie, Series, Episode }

/** A movie collection, e.g. "Alien Collection" (TMDB collection id). */
@Serializable
data class MovieCollection(val name: String, val tmdbId: String?)

/** One rating, e.g. IMDb 8.8 of 10 from 2689444 votes. */
@Serializable
data class Rating(val source: String, val value: Double, val max: Double, val votes: Long?)

/** An actor and the part played ("Brad Pitt" as "Tyler Durden"). */
@Serializable
data class CastMember(val name: String, val role: String?)

/** The video stream of a file, from its file info. */
@Serializable
data class VideoStream(
    val codec: String?,
    val width: Int?,
    val height: Int?,
    val aspect: Double?,
    val frameRate: Double?,
    /** Bits per second. */
    val bitrate: Long?,
    /** As written: "hdr10", "dolbyvision", ... */
    val hdrType: String?,
    val scanType: String?,
)

/** One audio stream of a file. */
@Serializable
data class AudioStream(val codec: String?, val channels: Int?, val language: String?, val bitrate: Long?)

/** The streams of a video file. */
@Serializable
data class StreamDetails(
    val video: VideoStream?,
    val audio: List<AudioStream>,
    /** Language codes of the subtitle streams. */
    val subtitles: List<String>,
)

/**
 * What is known about a movie, series or episode. Every field is optional:
 * a [MetadataSource] fills what it knows, and [fillFrom] lets another source
 * (e.g. TMDB) complete it later.
 */
@Serializable
data class Metadata(
    val kind: MediaKind,
    val title: String? = null,
    val originalTitle: String? = null,
    val year: Int? = null,
    val plot: String? = null,
    val tagline: String? = null,
    /** Out of 10. */
    val rating: Double? = null,
    /** Every rating the source has (IMDb, TMDB, Rotten Tomatoes, ...). */
    val ratings: List<Rating> = emptyList(),
    val runtimeMinutes: Int? = null,
    val genres: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val cast: List<CastMember> = emptyList(),
    val studios: List<String> = emptyList(),
    val countries: List<String> = emptyList(),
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
    /** All streams of the video file. */
    val streams: StreamDetails? = null,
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
        ratings = ratings.ifEmpty { other.ratings },
        runtimeMinutes = runtimeMinutes ?: other.runtimeMinutes,
        genres = genres.ifEmpty { other.genres },
        directors = directors.ifEmpty { other.directors },
        writers = writers.ifEmpty { other.writers },
        cast = cast.ifEmpty { other.cast },
        studios = studios.ifEmpty { other.studios },
        countries = countries.ifEmpty { other.countries },
        certification = certification ?: other.certification,
        premiered = premiered ?: other.premiered,
        endDate = endDate ?: other.endDate,
        status = status ?: other.status,
        durationSeconds = durationSeconds ?: other.durationSeconds,
        videoFormat = videoFormat ?: other.videoFormat,
        streams = streams ?: other.streams,
        collection = collection ?: other.collection,
        ids = other.ids + ids,
        season = season ?: other.season,
        episode = episode ?: other.episode,
        poster = poster ?: other.poster,
        fanart = fanart ?: other.fanart,
        thumb = thumb ?: other.thumb,
    )
}
