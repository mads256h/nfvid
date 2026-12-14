package io.github.mads256h.nfvid.arr

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl

/** A movie (Radarr) or series (Sonarr) found by a search. */
data class SearchResult(
    val kind: ArrKind,
    val title: String,
    val year: Int?,
    val overview: String?,
    val poster: HttpUrl?,
    /** Already in Sonarr / Radarr (not necessarily downloaded). */
    val inArr: Boolean,
    /** Radarr: the movie file is there. */
    val downloaded: Boolean,
    val tmdbId: Int?,
    /** "Drama, Crime · HBO · ended" */
    val details: String,
    /** The lookup JSON, sent back to add it. */
    internal val json: JsonObject,
) {
    val key: String get() = "${kind.name}:${json["tmdbId"]}:${json["tvdbId"]}:$title:$year"
    val displayTitle: String get() = if (year != null) "$title ($year)" else title

    companion object {
        internal fun of(kind: ArrKind, json: JsonObject, item: LookupItem) = SearchResult(
            kind = kind,
            title = item.title,
            year = item.year.takeIf { it > 0 },
            overview = item.overview?.takeIf { it.isNotBlank() },
            poster = item.images.poster() ?: item.remotePoster?.let { listOf(ArrImage("poster", it)).poster() },
            inArr = item.id > 0,
            downloaded = item.hasFile || item.movieFileId > 0,
            tmdbId = item.tmdbId.takeIf { it > 0 },
            details = listOfNotNull(
                item.genres.take(3).joinToString(", ").ifEmpty { null },
                item.network,
                item.seasons.count { it.seasonNumber > 0 }.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" },
                item.runtime.takeIf { it > 0 && kind == ArrKind.Radarr }?.let { "${it / 60} h ${it % 60} min" },
                item.status,
            ).joinToString(" · "),
            json = json,
        )
    }
}

/**
 * One download in the Sonarr / Radarr queue. Sonarr lists a season pack once
 * per episode; those records share the download id and become one download.
 */
data class Download(
    val key: String,
    val kind: ArrKind,
    val title: String,
    /** "Season 14 · 26 episodes", "S01E03 · Pilot" or null (movie). */
    val episodes: String?,
    val poster: HttpUrl?,
    /** The release name. */
    val release: String?,
    val quality: String?,
    val client: String?,
    val sizeBytes: Long,
    val leftBytes: Long,
    val timeLeft: Duration?,
    /** "Downloading", "Queued", "Import blocked", … */
    val status: String,
    /** Sonarr / Radarr reports a warning or error for it. */
    val problem: Boolean,
    val messages: List<String>,
    val added: String?,
) {
    val progress: Float get() = if (sizeBytes > 0) ((sizeBytes - leftBytes).toFloat() / sizeBytes).coerceIn(0f, 1f) else 0f

    companion object {
        /** Groups [records] of one server by download, newest first. */
        internal fun group(kind: ArrKind, records: List<QueueRecord>): List<Download> =
            records.groupBy { it.downloadId ?: "id:${it.id}" }
                .map { (id, group) -> of(kind, "${kind.name}:$id", group) }
                .sortedByDescending { it.added.orEmpty() }

        private fun of(kind: ArrKind, key: String, records: List<QueueRecord>): Download {
            val first = records.first()
            val media = first.series ?: first.movie
            val state = first.trackedDownloadState
            return Download(
                key = key,
                kind = kind,
                title = media?.let { if (kind == ArrKind.Radarr && it.year > 0) "${it.title} (${it.year})" else it.title }
                    ?: first.title.orEmpty(),
                episodes = episodes(records.mapNotNull { it.episode }),
                poster = media?.images?.poster(),
                release = first.title,
                quality = first.quality?.quality?.name,
                client = first.downloadClient,
                sizeBytes = first.size.toLong(),
                leftBytes = first.sizeleft.toLong(),
                timeLeft = first.timeleft?.let(::parseTimeLeft),
                status = statusLabel(first.status, state),
                problem = first.trackedDownloadStatus in PROBLEM_STATUSES || first.status in PROBLEM_QUEUE_STATUSES ||
                    state == "failed" || state == "failedPending",
                messages = messageLines(
                    records.mapNotNull { it.errorMessage },
                    records.flatMap { it.statusMessages },
                ),
                added = records.mapNotNull { it.added }.maxOrNull(),
            )
        }

        /**
         * The messages as lines: [errors], then sentences, then the reasons
         * given for files ("file: reason", or "reason (13 files)" when several
         * files share it). Sonarr also lists the release's files without a
         * reason; those are left out (a title without spaces is a file name).
         */
        internal fun messageLines(errors: List<String>, messages: List<StatusMessage>): List<String> {
            val sentences = messages.filter { it.messages.isEmpty() }.mapNotNull { it.title?.trim() }.filter { ' ' in it }
            val reasons = messages.flatMap { m -> m.messages.map { reason -> reason to m.title?.trim().orEmpty() } }
                .distinct()
                .groupBy({ it.first }, { it.second })
                .map { (reason, files) ->
                    when {
                        files.size > 1 -> "$reason (${files.size} files)"
                        files.single().isEmpty() -> reason
                        else -> "${files.single()}: $reason"
                    }
                }
            return (errors + sentences + reasons).filter { it.isNotBlank() }.distinct()
        }

        private val PROBLEM_STATUSES = setOf("warning", "error")
        private val PROBLEM_QUEUE_STATUSES = setOf("warning", "failed", "downloadClientUnavailable")

        internal fun episodes(episodes: List<QueueEpisode>): String? {
            if (episodes.isEmpty()) return null
            val sorted = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
            if (sorted.size == 1) {
                val e = sorted.first()
                val code = "S%02dE%02d".format(e.seasonNumber, e.episodeNumber)
                return listOfNotNull(code, e.title).joinToString(" · ")
            }
            val seasons = sorted.map { it.seasonNumber }.distinct()
            val season = if (seasons.size == 1) "Season ${seasons.first()}" else "Seasons ${seasons.first()}–${seasons.last()}"
            return "$season · ${sorted.size} episodes"
        }

        internal fun statusLabel(status: String?, state: String?): String = when (state) {
            "importBlocked" -> "Import blocked"
            "importPending" -> "Waiting to import"
            "importing" -> "Importing"
            "imported" -> "Imported"
            "failedPending", "failed" -> "Failed"
            else -> when (status) {
                "queued" -> "Queued"
                "paused" -> "Paused"
                "downloading" -> "Downloading"
                "delay" -> "Delayed"
                "completed" -> "Downloaded"
                "warning" -> "Warning"
                "failed" -> "Failed"
                "downloadClientUnavailable" -> "Download client unavailable"
                null -> "Unknown"
                else -> status.replaceFirstChar { it.uppercase() }
            }
        }

        /** "01:23:45" or "2.01:23:45" (days); null if it does not parse. */
        internal fun parseTimeLeft(text: String): Duration? {
            val (days, clock) = text.split('.', limit = 2).let { if (it.size == 2 && ':' in it[1]) it[0] to it[1] else "0" to text }
            val parts = clock.split(':')
            if (parts.size != 3) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val s = parts[2].substringBefore('.').toIntOrNull() ?: return null
            val d = days.toIntOrNull() ?: return null
            return d.days + h.hours + m.minutes + s.seconds
        }
    }
}
