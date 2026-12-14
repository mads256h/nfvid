package io.github.mads256h.nfvid.arr

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// The parts of the Sonarr / Radarr v3 API the app uses. Unknown fields are
// ignored; what is needed to add an item is sent back from the lookup JSON.

internal val ArrJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

/** `/initialize.json`: readable without a key while authentication is off for local addresses. */
@Serializable
internal data class Initialize(val apiKey: String, val version: String? = null)

@Serializable
internal data class SystemStatus(val appName: String? = null, val version: String? = null)

@Serializable
data class QualityProfile(val id: Int, val name: String)

@Serializable
data class RootFolder(val id: Int, val path: String)

@Serializable
data class ArrImage(val coverType: String, val remoteUrl: String? = null)

/** "poster" image URL; TMDB originals (often 2000x3000) are requested at 500 px wide. */
internal fun List<ArrImage>.poster(): HttpUrl? {
    val url = firstOrNull { it.coverType == "poster" }?.remoteUrl ?: return null
    return url.replace("image.tmdb.org/t/p/original/", "image.tmdb.org/t/p/w500/").toHttpUrlOrNull()
}

/** A movie or series from `movie/lookup` / `series/lookup` (or one already added). */
@Serializable
internal data class LookupItem(
    val title: String,
    val year: Int = 0,
    val overview: String? = null,
    /** Set (non-zero) when it is already in Sonarr / Radarr. */
    val id: Int = 0,
    val tmdbId: Int = 0,
    val tvdbId: Int = 0,
    val images: List<ArrImage> = emptyList(),
    val remotePoster: String? = null,
    val genres: List<String> = emptyList(),
    val runtime: Int = 0,
    /** Series: the network. */
    val network: String? = null,
    /** Series: "continuing", "ended", …; movie: "released", "announced", … */
    val status: String? = null,
    /** Movie: downloaded (Radarr 7 has only [movieFileId]). */
    val hasFile: Boolean = false,
    val movieFileId: Int = 0,
    /** Series: seasons. */
    val seasons: List<LookupSeason> = emptyList(),
)

@Serializable
internal data class LookupSeason(val seasonNumber: Int)

@Serializable
internal data class QueuePage(val totalRecords: Int = 0, val records: List<QueueRecord> = emptyList())

@Serializable
internal data class QueueRecord(
    val id: Long,
    val downloadId: String? = null,
    /** The release name. */
    val title: String? = null,
    val added: String? = null,
    /** queued, paused, downloading, completed, delay, warning, failed, downloadClientUnavailable, … */
    val status: String? = null,
    /** ok, warning, error */
    val trackedDownloadStatus: String? = null,
    /** downloading, importBlocked, importPending, importing, imported, failedPending, failed */
    val trackedDownloadState: String? = null,
    val statusMessages: List<StatusMessage> = emptyList(),
    val errorMessage: String? = null,
    val size: Double = 0.0,
    val sizeleft: Double = 0.0,
    /** "hh:mm:ss" or "d.hh:mm:ss" */
    val timeleft: String? = null,
    val downloadClient: String? = null,
    val quality: QueueQuality? = null,
    val series: QueueTitle? = null,
    val episode: QueueEpisode? = null,
    val movie: QueueTitle? = null,
)

@Serializable
internal data class StatusMessage(val title: String? = null, val messages: List<String> = emptyList())

@Serializable
internal data class QueueQuality(val quality: QualityName? = null)

@Serializable
internal data class QualityName(val name: String? = null)

@Serializable
internal data class QueueTitle(val title: String, val year: Int = 0, val images: List<ArrImage> = emptyList())

@Serializable
internal data class QueueEpisode(val seasonNumber: Int, val episodeNumber: Int, val title: String? = null)

/** A validation error from a failed request: `[{"errorMessage": …}]` or `{"message": …}`. */
@Serializable
internal data class ArrError(val errorMessage: String? = null, val message: String? = null)
