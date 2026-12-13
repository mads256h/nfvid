package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.browse.FileInfo
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.data.WatchState
import io.github.mads256h.nfvid.library.Episode
import io.github.mads256h.nfvid.library.LibraryEntry
import io.github.mads256h.nfvid.library.LibraryFolder
import io.github.mads256h.nfvid.library.LibraryRepository
import io.github.mads256h.nfvid.library.Season
import io.github.mads256h.nfvid.library.WatchProgress
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

/** What an info page is about. */
sealed interface InfoTarget {
    data class Movie(val folder: LibraryFolder) : InfoTarget

    data class Series(val folder: LibraryFolder) : InfoTarget

    data class SeasonOf(val series: LibraryFolder, val season: Season) : InfoTarget

    data class EpisodeOf(val series: LibraryFolder, val episode: Episode) : InfoTarget

    data class Collection(val group: LibraryEntry.Group) : InfoTarget
}

/**
 * Everything known about a movie, series, season, episode or collection: the
 * nfo metadata (ratings, credits, cast, ids), the files with their streams
 * and sizes, and what has been watched. Up / Down scroll, Back closes.
 */
@Composable
fun InfoScreen(
    target: InfoTarget,
    repository: LibraryRepository,
    directories: DirectoryRepository,
    history: WatchHistory,
) {
    val states = rememberWatchStates(history)
    when (target) {
        is InfoTarget.Movie -> MovieInfo(target.folder, repository, directories, states)
        is InfoTarget.Series -> SeriesInfo(target.folder, repository, states)
        is InfoTarget.SeasonOf -> SeasonInfo(target.series, target.season, repository, states)
        is InfoTarget.EpisodeOf -> EpisodeInfo(target.series, target.episode, repository, directories, states)
        is InfoTarget.Collection -> CollectionInfo(target.group, repository, states)
    }
}

@Composable
private fun MovieInfo(
    folder: LibraryFolder,
    repository: LibraryRepository,
    directories: DirectoryRepository,
    states: Map<String, WatchState>,
) {
    val item = rememberLibraryItem(folder, repository)
    val m = item?.metadata
    val videos = item?.listing?.videos.orEmpty()
    val files = rememberFileInfos(videos.map { it.url }, directories)
    val sections = metadataSections(m, item?.title) +
        videos.flatMapIndexed { i, video ->
            fileSections(
                video.name,
                video.url,
                files[video.url],
                // The nfo describes the movie's (first) file.
                streams = if (i == 0) m?.streams else null,
                watch = states[video.url.toString()],
                title = if (videos.size > 1) "File ${i + 1}" else "File",
            )
        } +
        listOfNotNull(infoSection("Folder", "Location" to displayUrl(folder.url)))
    InfoLayout(
        artwork = { Poster(m?.poster, folder.title, Modifier.fillMaxWidth()) },
        backdrop = m?.fanart,
        title = item?.title ?: folder.title,
        subtitle = metaLine(item, folder),
        sections = sections,
    )
}

@Composable
private fun SeriesInfo(folder: LibraryFolder, repository: LibraryRepository, states: Map<String, WatchState>) {
    val item = rememberLibraryItem(folder, repository)
    val m = item?.metadata
    val seasons = remember(item) { item?.listing?.let(Season::of).orEmpty() }
    val videos = rememberSeasonVideos(seasons, repository, needed = true)
    val progress = seriesProgress(videos, states)
    val sections = metadataSections(m, item?.title) + listOfNotNull(
        infoSection(
            "Seasons",
            seasons.map { season ->
                season.name to (videos[season]?.let { list -> episodesLine(WatchProgress.of(list, states)) } ?: "…")
            } + listOf("Total" to progress.takeIf { it.total > 0 }?.let(::episodesLine)),
        ),
        infoSection("Folder", "Location" to displayUrl(folder.url)),
    )
    InfoLayout(
        artwork = { Poster(m?.poster, folder.title, Modifier.fillMaxWidth()) },
        backdrop = m?.fanart,
        title = item?.title ?: folder.title,
        subtitle = metaLine(item, folder, m?.status, "Series"),
        sections = sections,
    )
}

@Composable
private fun SeasonInfo(series: LibraryFolder, season: Season, repository: LibraryRepository, states: Map<String, WatchState>) {
    val seriesItem = rememberLibraryItem(series, repository)
    val details = rememberLoad(season, 0, { repository.cached(season) }) { repository.season(series, season) }?.getOrNull()
    val episodes = details?.episodes.orEmpty()
    val first = formatDate(details?.firstAired)
    val last = formatDate(details?.lastAired)
    val sections = listOfNotNull(
        infoSection(
            "Season",
            "Series" to (seriesItem?.title ?: series.title),
            "Season" to season.name,
            "Episodes" to details?.let { episodes.size.toString() },
            "Aired" to if (first != null && last != null && first != last) "$first – $last" else first,
            "Total runtime" to details?.totalSeconds?.let(::formatDuration),
            "Video" to details?.videoFormats?.joinToString()?.ifEmpty { null },
            "Watched" to details?.let { progressStatus(WatchProgress.of(episodes.map(Episode::video), states)) },
        ),
        infoSection(
            "Episodes",
            episodes.map { episode ->
                (episode.code ?: episode.number?.toString() ?: "–") to listOfNotNull(
                    episode.title,
                    formatDate(episode.metadata?.premiered),
                    episode.metadata?.durationSeconds?.let(::formatDuration),
                    states[episode.video.url.toString()]?.takeIf { it.watched }?.let { "Watched" },
                ).joinToString(" · ")
            },
        ),
        infoSection("Folder", "Location" to displayUrl(season.url)),
    )
    InfoLayout(
        artwork = { Poster(season.poster ?: seriesItem?.metadata?.poster, season.name, Modifier.fillMaxWidth()) },
        backdrop = seriesItem?.metadata?.fanart,
        title = season.name,
        subtitle = seriesItem?.title ?: series.title,
        sections = sections,
    )
}

@Composable
private fun EpisodeInfo(
    series: LibraryFolder,
    episode: Episode,
    repository: LibraryRepository,
    directories: DirectoryRepository,
    states: Map<String, WatchState>,
) {
    val seriesItem = rememberLibraryItem(series, repository)
    val m = episode.metadata
    val file = rememberFileInfos(listOf(episode.video.url), directories)[episode.video.url]
    val sections = metadataSections(m, episode.title) +
        fileSections(episode.video.name, episode.video.url, file, m?.streams, states[episode.video.url.toString()])
    InfoLayout(
        artwork = { Still(m?.thumb, Modifier.fillMaxWidth()) },
        backdrop = seriesItem?.metadata?.fanart,
        title = listOfNotNull(episode.code, episode.title).joinToString(" · "),
        subtitle = seriesItem?.title ?: series.title,
        sections = sections,
        artworkWidth = 320,
    )
}

@Composable
private fun CollectionInfo(group: LibraryEntry.Group, repository: LibraryRepository, states: Map<String, WatchState>) {
    // The grid loaded every movie of the collection before grouping it.
    val items = group.folders.map { repository.cached(it) }
    val years = items.mapIndexedNotNull { i, item -> item?.year ?: group.folders[i].year }
    val minutes = items.map { it?.metadata?.runtimeMinutes }
    val watched = group.folders.map { WatchProgress.movie(repository.cached(it)?.listing?.videos.orEmpty(), states) }
    val first = items.firstOrNull()?.metadata
    val sections = listOfNotNull(
        infoSection(
            "Collection",
            "Name" to group.collection.name,
            "TMDB collection" to group.collection.tmdbId,
            "Movies" to group.folders.size.toString(),
            "Years" to years.takeIf { it.isNotEmpty() }?.let { if (it.min() == it.max()) "${it.min()}" else "${it.min()}–${it.max()}" },
            "Total runtime" to minutes.takeIf { m -> m.all { it != null } }?.sumOf { it!! }?.let { formatDuration(it * 60) },
            "Watched" to progressStatus(WatchProgress(watched.count { it?.watched == true }, group.folders.size)),
        ),
        infoSection(
            "Movies",
            group.folders.mapIndexed { i, folder ->
                val item = items[i]
                val year = item?.year ?: folder.year
                ((item?.title ?: folder.title) + (year?.let { " ($it)" } ?: "")) to listOfNotNull(
                    item?.metadata?.runtimeMinutes?.let { formatDuration(it * 60) },
                    item?.metadata?.rating?.let { "★ %.1f".format(it) },
                    item?.metadata?.videoFormat,
                    watched[i]?.let(::watchStatus),
                ).joinToString(" · ")
            },
        ),
    )
    InfoLayout(
        artwork = { Poster(first?.poster, group.collection.name, Modifier.fillMaxWidth()) },
        backdrop = first?.fanart,
        title = group.collection.name,
        subtitle = "${group.folders.size} movies · Collection",
        sections = sections,
    )
}

/**
 * The page: artwork on the left, the sections on the right. The text column
 * takes focus and scrolls with Up / Down (there is nothing to select).
 */
@Composable
private fun InfoLayout(
    artwork: @Composable () -> Unit,
    backdrop: HttpUrl?,
    title: String,
    subtitle: String?,
    sections: List<InfoSection>,
    artworkWidth: Int = 200,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val step = with(LocalDensity.current) { SCROLL_STEP.toPx() }
    InitialFocus(focus)

    Box(Modifier.fillMaxSize()) {
        Backdrop(backdrop, reveal = { 0f })
        Row(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Box(Modifier.width(artworkWidth.dp)) { artwork() }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .focusRequester(focus)
                    .focusable()
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        val by = when (event.key) {
                            Key.DirectionDown -> step
                            Key.DirectionUp -> -step
                            Key.PageDown, Key.ChannelDown -> step * 4
                            Key.PageUp, Key.ChannelUp -> -step * 4
                            else -> return@onKeyEvent false
                        }
                        scope.launch { scroll.animateScrollBy(by) }
                        true
                    }
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    subtitle?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                }
                sections.forEach { SectionView(it) }
            }
            ScrollIndicator(scroll.value, scroll.maxValue)
        }
    }
}

@Composable
private fun SectionView(section: InfoSection) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(section.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        section.rows.forEach { (label, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(200.dp),
                )
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
        section.text?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

/** A thin bar showing where in the page the view is, when it scrolls. */
@Composable
private fun ScrollIndicator(value: Int, max: Int) {
    if (max <= 0) return
    BoxWithConstraints(
        Modifier.width(4.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(2.dp)),
    ) {
        val thumb = maxHeight / 6
        Box(
            Modifier
                .offset(y = (maxHeight - thumb) * (value.toFloat() / max))
                .height(thumb)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(2.dp)),
        )
    }
}

/** Size and date of each of [urls], from HEAD requests (absent until known). */
@Composable
private fun rememberFileInfos(urls: List<HttpUrl>, directories: DirectoryRepository): Map<HttpUrl, FileInfo?> {
    var infos by remember(urls) { mutableStateOf(emptyMap<HttpUrl, FileInfo?>()) }
    LaunchedEffect(urls) {
        infos = coroutineScope { urls.map { url -> async { url to directories.fileInfo(url) } }.awaitAll().toMap() }
    }
    return infos
}

/** "10 episodes · 3 watched" */
private fun episodesLine(progress: WatchProgress): String = listOfNotNull(
    if (progress.total == 1) "1 episode" else "${progress.total} episodes",
    when {
        progress.watched == 0 -> null
        progress.complete -> "all watched"
        else -> "${progress.watched} watched"
    },
).joinToString(" · ")

private val SCROLL_STEP = 160.dp
