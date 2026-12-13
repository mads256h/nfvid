package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.library.Episode
import io.github.mads256h.nfvid.library.LibraryFolder
import io.github.mads256h.nfvid.library.LibraryRepository
import io.github.mads256h.nfvid.library.Season
import io.github.mads256h.nfvid.library.SeasonDetails
import io.github.mads256h.nfvid.library.WatchProgress
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.data.WatchState
import okhttp3.HttpUrl

/**
 * A series: its artwork and details, and a row of seasons. The focused
 * season's summary (episodes, air dates, runtime) shows above the row.
 */
@Composable
fun SeriesScreen(
    folder: LibraryFolder,
    repository: LibraryRepository,
    history: WatchHistory,
    onOpenSeason: (Season) -> Unit,
    onOpenInfo: (InfoTarget) -> Unit,
    onBrowseFiles: () -> Unit,
) {
    var reloads by remember { mutableIntStateOf(0) }
    val state = rememberLoad(folder, reloads, { repository.cached(folder) }) { repository.load(folder) }
    val item = state?.getOrNull()
    val seasons = remember(item) { item?.listing?.let(Season::of).orEmpty() }
    val focus = rememberListFocus(ready = seasons.isNotEmpty())
    val focused = seasons.firstOrNull { it.url.toString() == focus.focusedKey } ?: seasons.firstOrNull()
    val shown = rememberSettled(focused)
    val shownDetails = shown?.let { season ->
        rememberLoad(season, 0, { repository.cached(season) }) { repository.season(folder, season) }?.getOrNull()
    }
    val states = rememberWatchStates(history)
    val seasonVideos = rememberSeasonVideos(seasons, repository, WatchProgress.anyUnder(folder.url.toString(), states))
    val progress = seriesProgress(seasonVideos, states)
    // The season whose long-press menu is open.
    var menu by remember { mutableStateOf<Season?>(null) }
    val fallbackFocus = remember { FocusRequester() }
    var rowFocused by remember { mutableStateOf(false) }
    // Resting on a season fades the rest and shows the series fanart.
    val fade = rememberSpotlight(focused, rowFocused)

    Box(Modifier.fillMaxSize()) {
        Backdrop(item?.metadata?.fanart, reveal = { fade.value })
        Column(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.height(200.dp).graphicsLayer { alpha = 1f - fade.value }, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Poster(item?.metadata?.poster, folder.title, Modifier.width(133.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        item?.title ?: folder.title,
                        style = MaterialTheme.typography.headlineLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        metaLine(item, folder, item?.metadata?.status, seasonCount(seasons), watchedSummary(progress)),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    item?.metadata?.plot?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedButton(
                    onClick = onBrowseFiles,
                    modifier = if (state != null && seasons.isEmpty()) Modifier.focusRequester(fallbackFocus) else Modifier,
                ) { Text("Browse files") }
            }
            state?.exceptionOrNull()?.let {
                Text("Could not load this series: ${it.message}", color = MaterialTheme.colorScheme.error)
                Button(onClick = { reloads++ }) { Text("Retry") }
            }
            if (item != null && seasons.isEmpty()) {
                Text("No seasons or episodes in this folder", color = MaterialTheme.colorScheme.error)
            }
            if (shown != null) {
                Text(
                    listOfNotNull(shown.name, shownDetails?.let(::seasonSummary)).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val keys = remember(seasons) { seasons.map { it.url.toString() } }
            LazyRow(
                state = rememberLazyListState(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(FOCUS_ROOM),
                modifier = Modifier.bleed(FOCUS_ROOM).onFocusChanged { rowFocused = it.hasFocus },
            ) {
                items(seasons, key = { it.url.toString() }) { season ->
                    val dimmed = season != focused
                    // Spaced so the focused (enlarged) card does not cover its label.
                    Column(
                        Modifier.width(110.dp).graphicsLayer { if (dimmed) alpha = dimmedAlpha(fade.value) },
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Card(
                            onClick = { onOpenSeason(season) },
                            onLongClick = { menu = season },
                            modifier = with(focus) { Modifier.trackFocus(season.url.toString(), keys) },
                        ) {
                            Box {
                                Poster(season.poster ?: item?.metadata?.poster, season.name, Modifier.fillMaxWidth())
                                WatchOverlay(seasonVideos[season]?.let { WatchProgress.of(it, states) })
                            }
                        }
                        Text(season.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    }
                }
            }
        }
    }
    if (state != null && seasons.isEmpty()) InitialFocus(fallbackFocus)
    menu?.let { season ->
        val seasonProgress = seasonVideos[season]?.let { WatchProgress.of(it, states) }
        WatchMenu(
            "${item?.title ?: folder.title} · ${season.name}",
            history,
            canMarkWatched = seasonProgress?.complete != true,
            canMarkUnwatched = WatchProgress.anyUnder(season.url.toString(), states),
            canClearResume = false,
            videos = { repository.videos(season).map { it.url } },
            onDismiss = { menu = null },
            onInfo = { onOpenInfo(InfoTarget.SeasonOf(folder, season)) },
        )
    }
}

/**
 * The episodes of one season: a list on the left and the focused episode's
 * details (still, air date, runtime, format, plot) on the right. OK plays.
 */
@Composable
fun SeasonScreen(
    series: LibraryFolder,
    season: Season,
    repository: LibraryRepository,
    history: WatchHistory,
    onPlay: (episode: Episode, title: String, fromStart: Boolean) -> Unit,
    onOpenInfo: (InfoTarget) -> Unit,
    onBrowseFiles: () -> Unit,
) {
    val seriesItem = rememberLibraryItem(series, repository)
    var reloads by remember { mutableIntStateOf(0) }
    val state = rememberLoad(season, reloads, { repository.cached(season) }) { repository.season(series, season) }
    val details = state?.getOrNull()
    val episodes = details?.episodes.orEmpty()
    val focus = rememberListFocus(ready = episodes.isNotEmpty())
    val keys = remember(episodes) { episodes.map { it.video.url.toString() } }
    val focused = episodes.firstOrNull { it.video.url.toString() == focus.focusedKey } ?: episodes.firstOrNull()
    val seriesTitle = seriesItem?.title ?: series.title
    val fallbackFocus = remember { FocusRequester() }

    val states = rememberWatchStates(history)
    // The episode whose long-press menu is open.
    var menu by remember { mutableStateOf<Episode?>(null) }

    fun play(episode: Episode, fromStart: Boolean = false) {
        onPlay(episode, listOfNotNull(seriesTitle, episode.code, episode.title).joinToString(" · "), fromStart)
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(seriesItem?.metadata?.fanart)
        Column(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Poster(season.poster ?: seriesItem?.metadata?.poster, season.name, Modifier.width(64.dp))
                Column(Modifier.weight(1f)) {
                    Text(seriesTitle, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(season.name, style = MaterialTheme.typography.headlineMedium)
                    details?.let {
                        val watched = watchedSummary(WatchProgress.of(episodes.map(Episode::video), states))
                        Text(listOfNotNull(seasonSummary(it), watched).joinToString(" · "), style = MaterialTheme.typography.titleSmall)
                    }
                }
                OutlinedButton(
                    onClick = onBrowseFiles,
                    modifier = if (state != null && episodes.isEmpty()) Modifier.focusRequester(fallbackFocus) else Modifier,
                ) { Text("Browse files") }
            }
            state?.exceptionOrNull()?.let {
                Text("Could not load this season: ${it.message}", color = MaterialTheme.colorScheme.error)
                Button(onClick = { reloads++ }) { Text("Retry") }
            }
            if (details != null && episodes.isEmpty()) {
                Text("No episodes in this folder", color = MaterialTheme.colorScheme.error)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                LazyColumn(
                    state = rememberLazyListState(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(0.45f).fillMaxHeight(),
                ) {
                    items(episodes, key = { it.video.url.toString() }) { episode ->
                        val watch = states[episode.video.url.toString()]
                        ListItem(
                            selected = false,
                            onClick = { play(episode) },
                            onLongClick = { menu = episode },
                            headlineContent = {
                                Text(
                                    listOfNotNull(episode.number?.let { "$it." }, episode.title).joinToString(" "),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            supportingContent = {
                                val line = listOfNotNull(
                                    watch?.let(::watchLine) ?: episode.metadata?.durationSeconds?.let(::formatDuration),
                                    formatDate(episode.metadata?.premiered),
                                ).joinToString(" · ")
                                if (line.isNotEmpty()) Text(line, maxLines = 1)
                            },
                            leadingContent = {
                                Box(Modifier.width(96.dp)) {
                                    Still(episode.metadata?.thumb, Modifier.fillMaxWidth())
                                    watch?.let { WatchOverlay(it.watched, it.resumeFraction) }
                                }
                            },
                            modifier = with(focus) { Modifier.trackFocus(episode.video.url.toString(), keys) },
                        )
                    }
                }
                focused?.let { EpisodeDetails(it, Modifier.weight(1f)) }
            }
        }
    }
    if (state != null && episodes.isEmpty()) InitialFocus(fallbackFocus)
    menu?.let { episode ->
        val watch = states[episode.video.url.toString()]
        WatchMenu(
            listOfNotNull(episode.code, episode.title).joinToString(" · "),
            history,
            canMarkWatched = watch?.watched != true,
            canMarkUnwatched = watch != null,
            canClearResume = watch?.resumeFraction != null,
            videos = { listOf(episode.video.url) },
            onDismiss = { menu = null },
            onInfo = { onOpenInfo(InfoTarget.EpisodeOf(series, episode)) },
            extra = if (watch?.resumeFraction != null) {
                listOf(
                    "Play from start" to {
                        menu = null
                        play(episode, fromStart = true)
                    },
                )
            } else {
                emptyList()
            },
        )
    }
}

@Composable
private fun EpisodeDetails(episode: Episode, modifier: Modifier = Modifier) {
    val m = episode.metadata
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Still(m?.thumb, Modifier.heightIn(max = 170.dp))
        Text(
            listOfNotNull(episode.code, episode.title).joinToString(" · "),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val line = listOfNotNull(
            formatDate(m?.premiered)?.let { "Aired $it" },
            m?.durationSeconds?.let(::formatDuration),
            m?.videoFormat,
            m?.rating?.let { "★ %.1f".format(it) },
        ).joinToString(" · ")
        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.titleSmall)
        Text(
            m?.plot ?: if (m == null) "No information for this episode" else "",
            style = MaterialTheme.typography.bodyMedium,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An episode still (16:9), or an empty frame without one. */
@Composable
internal fun Still(url: HttpUrl?, modifier: Modifier = Modifier) {
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (url != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(url.toString()).crossfade(true).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** "Watched", or "12 min left" for an episode with a resume position. */
private fun watchLine(state: WatchState): String? {
    val left = state.durationMs - state.positionMs
    return when {
        state.resumeFraction != null -> "${formatDuration((left / 1000).toInt())} left"
        state.watched -> "Watched"
        else -> null
    }
}

/** "10 episodes · Dec 14, 2015 – Feb 2, 2016 · 7 h 33 min · 4K HDR10" */
private fun seasonSummary(details: SeasonDetails): String {
    val count = details.episodes.size
    val first = formatDate(details.firstAired)
    val last = formatDate(details.lastAired)
    return listOfNotNull(
        if (count == 1) "1 episode" else "$count episodes",
        when {
            first == null -> null
            last == null || last == first -> first
            else -> "$first – $last"
        },
        details.totalSeconds?.let(::formatDuration),
        details.videoFormats.firstOrNull(),
    ).joinToString(" · ")
}

private fun seasonCount(seasons: List<Season>): String? {
    val regular = seasons.count { it.number != null && it.number > 0 }
    return when (regular) {
        0 -> null
        1 -> "1 season"
        else -> "$regular seasons"
    }
}

/**
 * Runs [load] for [key] (again when [reloads] changes), starting from
 * [cached]. Null while loading; a failure is kept as a [Result].
 */
@Composable
internal fun <K, T : Any> rememberLoad(key: K, reloads: Int, cached: () -> T?, load: suspend () -> T): Result<T>? {
    val state = remember(key) { mutableStateOf(cached()?.let { Result.success(it) }) }
    LaunchedEffect(key, reloads) {
        if (state.value?.isSuccess != true) {
            state.value = try {
                Result.success(load())
            } catch (e: BrowseException) {
                Result.failure(e)
            }
        }
    }
    return state.value
}
