package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.data.WatchState

/** How many of a group's videos (a season, series or collection) are watched. */
data class WatchProgress(val watched: Int, val total: Int) {
    val fraction: Float get() = if (total == 0) 0f else watched.toFloat() / total

    /** Everything watched (and there is something). */
    val complete: Boolean get() = total > 0 && watched >= total

    operator fun plus(other: WatchProgress) = WatchProgress(watched + other.watched, total + other.total)

    companion object {
        val NONE = WatchProgress(0, 0)

        /** Watched videos among [videos]. */
        fun of(videos: List<DirectoryEntry>, states: Map<String, WatchState>) =
            WatchProgress(videos.count { states[it.url.toString()]?.watched == true }, videos.size)

        /**
         * A movie's state from its [videos] (usually one): watched if any is,
         * resuming the most recently played one that has a position.
         */
        fun movie(videos: List<DirectoryEntry>, states: Map<String, WatchState>): WatchState? {
            val found = videos.mapNotNull { states[it.url.toString()] }
            if (found.isEmpty()) return null
            val resume = found.filter { it.resumeFraction != null }.maxByOrNull { it.updated }
            return WatchState(
                positionMs = resume?.positionMs ?: 0,
                durationMs = resume?.durationMs ?: 0,
                watched = found.any { it.watched },
                updated = found.maxOf { it.updated },
            )
        }

        /** Whether anything under [folderUrl] has a state, so progress is worth loading. */
        fun anyUnder(folderUrl: String, states: Map<String, WatchState>) = states.keys.any { it.startsWith(folderUrl) }
    }
}
