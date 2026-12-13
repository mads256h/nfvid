package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.data.WatchState
import io.github.mads256h.nfvid.library.LibraryRepository
import io.github.mads256h.nfvid.library.Season
import io.github.mads256h.nfvid.library.WatchProgress
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

/** The watch history as state: recomposes readers when anything changes. */
@Composable
internal fun rememberWatchStates(history: WatchHistory): Map<String, WatchState> =
    history.states.collectAsState().value

/**
 * Drawn over a poster or still: an eye in the corner when [watched], and a
 * thin bar along the bottom for [fraction] (resume position or share of
 * episodes watched) when it is between 0 and 1.
 */
@Composable
internal fun BoxScope.WatchOverlay(watched: Boolean, fraction: Float?) {
    if (watched) {
        Icon(
            Eye,
            contentDescription = "Watched",
            tint = Color.White,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                .padding(4.dp)
                .size(16.dp),
        )
    }
    if (fraction != null && fraction > 0f && fraction < 1f) {
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(4.dp)
                .background(Color.Black.copy(alpha = 0.6f)),
        ) {
            // At least a sliver, so a position just after the start still shows.
            Box(Modifier.fillMaxWidth(fraction.coerceAtLeast(0.04f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        }
    }
}

/** [WatchOverlay] for a group of videos. */
@Composable
internal fun BoxScope.WatchOverlay(progress: WatchProgress?) {
    if (progress != null) WatchOverlay(progress.complete, progress.fraction)
}

/**
 * The video files of each of [seasons], from cached listings or fetched once
 * [needed] (only then: a series nobody watched needs no progress). Seasons
 * that fail to load are left out.
 */
@Composable
internal fun rememberSeasonVideos(
    seasons: List<Season>,
    repository: LibraryRepository,
    needed: Boolean,
): Map<Season, List<DirectoryEntry>> {
    val videos = remember(seasons) {
        mutableStateOf(seasons.mapNotNull { s -> repository.cachedVideos(s)?.let { s to it } }.toMap())
    }
    LaunchedEffect(seasons, needed) {
        val missing = seasons.filter { it !in videos.value }
        if (!needed || missing.isEmpty()) return@LaunchedEffect
        val loaded = coroutineScope {
            missing.map { season ->
                async {
                    try {
                        season to repository.videos(season)
                    } catch (_: BrowseException) {
                        null // logged by the directory repository
                    }
                }
            }.awaitAll().filterNotNull()
        }
        videos.value += loaded
    }
    return videos.value
}

/** A series' progress: its episodes, not counting specials. */
internal fun seriesProgress(videos: Map<Season, List<DirectoryEntry>>, states: Map<String, WatchState>): WatchProgress =
    videos.entries.filter { it.key.number != 0 }
        .fold(WatchProgress.NONE) { sum, (_, list) -> sum + WatchProgress.of(list, states) }

/** "3 of 10 watched", or null when none are. */
internal fun watchedSummary(progress: WatchProgress): String? = when {
    progress.watched == 0 -> null
    progress.complete -> "Watched"
    else -> "${progress.watched} of ${progress.total} watched"
}

/** "Resume from 1:02:03" for a video with a position. */
internal fun resumeLabel(state: WatchState?): String? =
    state?.takeIf { it.resumeFraction != null }?.let { "Resume from ${formatTime(it.positionMs)}" }

/** Material's "visibility" icon. */
private val Eye: ImageVector by lazy {
    ImageVector.Builder("Eye", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes(
                "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5z" +
                    "M12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z" +
                    "M12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z",
            ),
            fill = SolidColor(Color.White),
        )
        .build()
}

/** A series' progress, once anything in it was watched (null before). */
@Composable
internal fun rememberSeriesProgress(
    folderUrl: HttpUrl,
    listing: DirectoryListing,
    repository: LibraryRepository,
    states: Map<String, WatchState>,
): WatchProgress? {
    val needed = WatchProgress.anyUnder(folderUrl.toString(), states)
    val seasons = remember(listing) { Season.of(listing) }
    val videos = rememberSeasonVideos(seasons, repository, needed)
    return if (needed) seriesProgress(videos, states) else null
}

/**
 * Long-press menu for something with [videos] (loaded when an option is
 * chosen): "Info" (with [onInfo]), [extra] options, then mark as watched, mark as unwatched
 * (which also forgets resume positions) and clear the resume position.
 */
@Composable
internal fun WatchMenu(
    title: String,
    history: WatchHistory,
    canMarkWatched: Boolean,
    canMarkUnwatched: Boolean,
    canClearResume: Boolean,
    videos: suspend () -> List<HttpUrl>,
    onDismiss: () -> Unit,
    extra: List<Pair<String, () -> Unit>> = emptyList(),
    onInfo: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    fun withVideos(action: (List<HttpUrl>) -> Unit): () -> Unit = {
        scope.launch {
            try {
                action(videos())
            } catch (_: BrowseException) {
                // Logged by the repository; nothing to change.
            }
            onDismiss()
        }
    }
    OptionsDialog(
        title = title,
        options = buildList {
            if (onInfo != null) {
                add(
                    "Info" to {
                        onDismiss()
                        onInfo()
                    },
                )
            }
            addAll(extra)
            if (canMarkWatched) add("Mark as watched" to withVideos { history.setWatched(it, true) })
            if (canMarkUnwatched) add("Mark as unwatched" to withVideos { history.setWatched(it, false) })
            if (canClearResume) add("Clear resume position" to withVideos(history::clearResume))
            add("Cancel" to onDismiss)
        },
        onDismiss = onDismiss,
    )
}
