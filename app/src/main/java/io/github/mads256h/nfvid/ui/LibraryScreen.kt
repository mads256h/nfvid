package io.github.mads256h.nfvid.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.library.LibraryFolder
import io.github.mads256h.nfvid.library.LibraryEntry
import io.github.mads256h.nfvid.library.LibraryItem
import io.github.mads256h.nfvid.library.LibraryRepository
import io.github.mads256h.nfvid.library.Season
import io.github.mads256h.nfvid.library.WatchProgress
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.data.WatchState
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.FormatStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl

/**
 * A library folder (movies or series named with id tags) as a poster grid.
 * The focused item's fanart, title and plot fill the top of the screen.
 * With [groupCollections], movies of the same collection share one card
 * (this loads every item's metadata first). "Browse files" (above the grid,
 * if [onBrowseFiles] is given) shows the plain file list instead.
 */
@Composable
fun LibraryGrid(
    title: String,
    folders: List<LibraryFolder>,
    repository: LibraryRepository,
    history: WatchHistory,
    focus: ListFocus,
    groupCollections: Boolean,
    onOpenMovie: (LibraryFolder) -> Unit,
    onOpenSeries: (LibraryFolder) -> Unit,
    onOpenCollection: (LibraryEntry.Group) -> Unit,
    onOpenInfo: (InfoTarget) -> Unit,
    onOpenFolder: (HttpUrl) -> Unit,
    onBrowseFiles: (() -> Unit)?,
    /** Shown in place of [title] (the home screen's tabs). */
    header: (@Composable RowScope.() -> Unit)? = null,
    /** Whether to move focus into the grid once it is shown. */
    takeFocus: Boolean = true,
) {
    val loaded = if (groupCollections) rememberAllLoaded(folders, repository) else folders.size
    val entries = remember(folders, groupCollections, loaded == folders.size) {
        when {
            !groupCollections -> LibraryEntry.singles(folders)
            loaded < folders.size -> null
            else -> LibraryEntry.grouped(
                folders,
                collectionOf = { repository.cached(it)?.metadata?.collection },
                yearOf = { repository.cached(it)?.year },
            )
        }
    }
    val keys = remember(entries) { entries.orEmpty().map { it.key } }
    val focused = entries?.let { list -> list.firstOrNull { it.key == focus.focusedKey } ?: list.firstOrNull() }
    InitialFocus(focus.requester, ready = takeFocus && entries != null)
    // The backdrop and details follow focus after a short pause, so scrolling
    // quickly through the grid does not load every fanart.
    val shown = rememberSettled(focused)
    val shownFolder = when (shown) {
        is LibraryEntry.Single -> shown.folder
        is LibraryEntry.Group -> shown.folders.first()
        null -> null
    }
    val shownItem = shownFolder?.let { rememberLibraryItem(it, repository) }
    var gridFocused by remember { mutableStateOf(false) }
    val fade = rememberSpotlight(focused, gridFocused)
    val states = rememberWatchStates(history)
    // The card whose long-press menu (watched / unwatched) is open.
    var menu by remember { mutableStateOf<LibraryEntry?>(null) }
    val scope = rememberCoroutineScope()

    fun open(entry: LibraryEntry) {
        if (entry is LibraryEntry.Group) return onOpenCollection(entry)
        val folder = (entry as LibraryEntry.Single).folder
        scope.launch {
            val item = try {
                repository.load(folder)
            } catch (_: BrowseException) {
                null
            }
            when {
                item == null -> onOpenFolder(folder.url)
                item.isSeries -> onOpenSeries(folder)
                else -> onOpenMovie(folder)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(shownItem?.metadata?.fanart, reveal = { fade.value })
        Column(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.graphicsLayer { alpha = 1f - fade.value },
            ) {
                if (header != null) {
                    header()
                } else {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (onBrowseFiles != null) OutlinedButton(onClick = onBrowseFiles) { Text("Browse files") }
            }
            when (shown) {
                is LibraryEntry.Group -> CollectionDetails(shown, repository, Modifier.height(DETAILS_HEIGHT))
                else -> Details(shownFolder, shownItem, Modifier.height(DETAILS_HEIGHT))
            }
            if (entries == null) {
                Text("Loading… $loaded / ${folders.size}", style = MaterialTheme.typography.titleMedium)
                return@Column
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(COLUMNS),
                state = rememberLazyGridState(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(FOCUS_ROOM),
                modifier = Modifier.weight(1f).bleed(FOCUS_ROOM).onFocusChanged { gridFocused = it.hasFocus },
            ) {
                items(entries, key = { it.key }) { entry ->
                    val dimmed = entry != focused
                    val modifier = with(focus) { Modifier.trackFocus(entry.key, keys) }
                        .graphicsLayer { if (dimmed) alpha = dimmedAlpha(fade.value) }
                    when (entry) {
                        is LibraryEntry.Single -> PosterCard(
                            entry.folder,
                            rememberLibraryItem(entry.folder, repository),
                            repository,
                            states,
                            onClick = { open(entry) },
                            onLongClick = { menu = entry },
                            modifier = modifier,
                        )
                        is LibraryEntry.Group -> CollectionCard(
                            entry,
                            repository,
                            collectionProgress(entry, repository, states),
                            onClick = { open(entry) },
                            onLongClick = { menu = entry },
                            modifier = modifier,
                        )
                    }
                }
            }
        }
    }
    menu?.let { EntryMenu(it, repository, history, states, onOpenInfo, onDismiss = { menu = null }) }
}

/**
 * Loads the metadata of all [folders] (a few at a time); returns how many are
 * done. Folders already cached count at once, so a revisit is instant.
 */
@Composable
private fun rememberAllLoaded(folders: List<LibraryFolder>, repository: LibraryRepository): Int {
    val done = remember(folders) { mutableIntStateOf(folders.count { repository.cached(it) != null }) }
    LaunchedEffect(folders) {
        val missing = folders.filter { repository.cached(it) == null }
        if (missing.isEmpty()) return@LaunchedEffect
        val permits = Semaphore(PARALLEL_LOADS)
        coroutineScope {
            for (folder in missing) {
                launch {
                    permits.withPermit {
                        try {
                            repository.load(folder)
                        } catch (_: BrowseException) {
                            // Logged by the repository; shown as a single item.
                        }
                    }
                    done.intValue++
                }
            }
        }
    }
    return done.intValue
}

/** A collection: its first movie's poster, with the name and count along the bottom. */
@Composable
private fun CollectionCard(
    group: LibraryEntry.Group,
    repository: LibraryRepository,
    progress: WatchProgress,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(onClick = onClick, onLongClick = onLongClick, modifier = modifier.aspectRatio(POSTER_RATIO)) {
        Box(Modifier.fillMaxSize()) {
            Poster(repository.cached(group.folders.first())?.metadata?.poster, group.collection.name, Modifier.fillMaxSize())
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            ) {
                Text(
                    group.collection.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${group.folders.size} movies",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.8f),
                )
            }
            WatchOverlay(progress)
        }
    }
}

/** "The Lord of the Rings Collection", "3 movies · 2001–2003 · Collection" and the titles. */
@Composable
private fun CollectionDetails(group: LibraryEntry.Group, repository: LibraryRepository, modifier: Modifier = Modifier) {
    val items = group.folders.map { repository.cached(it) }
    val years = items.mapIndexedNotNull { i, item -> item?.year ?: group.folders[i].year }
    Column(modifier.fillMaxWidth(0.6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            group.collection.name,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val span = when {
            years.isEmpty() -> null
            years.min() == years.max() -> "${years.min()}"
            else -> "${years.min()}–${years.max()}"
        }
        Text(
            listOfNotNull("${group.folders.size} movies", span, "Collection").joinToString(" · "),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            group.folders.mapIndexed { i, folder ->
                val year = items[i]?.year ?: folder.year
                (items[i]?.title ?: folder.title) + (year?.let { " ($it)" } ?: "")
            }.joinToString("\n"),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A movie with its details, artwork and a Play button per video file. */
@Composable
fun MovieScreen(
    folder: LibraryFolder,
    repository: LibraryRepository,
    history: WatchHistory,
    onPlay: (video: DirectoryEntry, title: String, fromStart: Boolean) -> Unit,
    onBrowseFiles: () -> Unit,
) {
    var reloads by remember { mutableStateOf(0) }
    val state by produceState<Result<LibraryItem>?>(repository.cached(folder)?.let { Result.success(it) }, reloads) {
        if (value?.isSuccess != true) {
            value = try {
                Result.success(repository.load(folder))
            } catch (e: BrowseException) {
                Result.failure(e)
            }
        }
    }
    val item = state?.getOrNull()
    val metadata = item?.metadata
    val states = rememberWatchStates(history)
    val videos = item?.listing?.videos.orEmpty()
    val watch = WatchProgress.movie(videos, states)
    val firstButton = remember { FocusRequester() }

    Box(Modifier.fillMaxSize()) {
        Backdrop(metadata?.fanart)
        Row(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Box(Modifier.width(220.dp)) {
                Poster(metadata?.poster, folder.title, Modifier.fillMaxWidth())
                watch?.let { WatchOverlay(it.watched, it.resumeFraction) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                Text(
                    item?.title ?: folder.title,
                    style = MaterialTheme.typography.displaySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(metaLine(item, folder), style = MaterialTheme.typography.titleMedium)
                metadata?.tagline?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic)
                }
                metadata?.plot?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
                val credits = buildList {
                    metadata?.directors?.takeIf { it.isNotEmpty() }?.let { add("Directed by ${it.joinToString()}") }
                    metadata?.collection?.let { add("Part of ${it.name}") }
                }
                if (credits.isNotEmpty()) {
                    Text(
                        credits.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state?.exceptionOrNull()?.let {
                    Text("Could not load this movie: ${it.message}", color = MaterialTheme.colorScheme.error)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                    val playTitle = item?.let { if (it.year != null) "${it.title} (${it.year})" else it.title }
                        ?: folder.displayTitle
                    // Play resumes where the video was left; "Play from start" starts over.
                    var resumable: DirectoryEntry? = null
                    videos.forEachIndexed { i, video ->
                        val resume = resumeLabel(states[video.url.toString()])
                        if (resume != null && resumable == null) resumable = video
                        Button(
                            onClick = { onPlay(video, playTitle, false) },
                            modifier = if (i == 0) Modifier.focusRequester(firstButton) else Modifier,
                        ) {
                            val label = when {
                                videos.size == 1 -> resume ?: "Play"
                                resume != null -> "Resume ${video.name}"
                                else -> "Play ${video.name}"
                            }
                            Text(label, maxLines = 1)
                        }
                    }
                    resumable?.let { video ->
                        OutlinedButton(onClick = { onPlay(video, playTitle, true) }) { Text("Play from start") }
                    }
                    if (videos.isNotEmpty()) {
                        val watched = watch?.watched == true
                        OutlinedButton(onClick = { history.setWatched(videos.map { it.url }, !watched) }) {
                            Text(if (watched) "Mark as unwatched" else "Mark as watched")
                        }
                    }
                    if (state?.isFailure == true) {
                        Button(onClick = { reloads++ }, modifier = Modifier.focusRequester(firstButton)) { Text("Retry") }
                    }
                    OutlinedButton(
                        onClick = onBrowseFiles,
                        modifier = if (item != null && videos.isEmpty()) Modifier.focusRequester(firstButton) else Modifier,
                    ) { Text("Browse files") }
                }
                if (item != null && item.listing.videos.isEmpty()) {
                    Text("No video file in this folder", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    InitialFocus(firstButton, ready = state != null)
}

/** Loads [folder]'s item (cached ones at once); null until loaded or if it fails. */
@Composable
internal fun rememberLibraryItem(folder: LibraryFolder, repository: LibraryRepository): LibraryItem? {
    // Keyed state: produceState would keep the previous folder's item when [folder] changes.
    val item = remember(folder) { mutableStateOf(repository.cached(folder)) }
    LaunchedEffect(folder) {
        if (item.value == null) {
            item.value = try {
                repository.load(folder)
            } catch (_: BrowseException) {
                null // logged by the repository; the folder name is shown instead
            }
        }
    }
    return item.value
}

@Composable
private fun Details(folder: LibraryFolder?, item: LibraryItem?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(0.6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (folder == null) return@Column
        Text(
            item?.title ?: folder.title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(metaLine(item, folder, if (item?.isSeries == true) "Series" else null), style = MaterialTheme.typography.titleSmall)
        item?.metadata?.plot?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PosterCard(
    folder: LibraryFolder,
    item: LibraryItem?,
    repository: LibraryRepository,
    states: Map<String, WatchState>,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(onClick = onClick, onLongClick = onLongClick, modifier = modifier.aspectRatio(POSTER_RATIO)) {
        Box(Modifier.fillMaxSize()) {
            Poster(item?.metadata?.poster, folder.displayTitle, Modifier.fillMaxSize())
            when {
                item == null -> {}
                item.isSeries -> WatchOverlay(rememberSeriesProgress(folder.url, item.listing, repository, states))
                else -> WatchProgress.movie(item.listing.videos, states)?.let { WatchOverlay(it.watched, it.resumeFraction) }
            }
        }
    }
}

/** Watched movies of a collection (their items are loaded: grouping needs them). */
private fun collectionProgress(group: LibraryEntry.Group, repository: LibraryRepository, states: Map<String, WatchState>) =
    WatchProgress(
        group.folders.count { WatchProgress.movie(repository.cached(it)?.listing?.videos.orEmpty(), states)?.watched == true },
        group.folders.size,
    )

/** The long-press menu of a grid card: mark a movie, a whole series or a collection. */
@Composable
private fun EntryMenu(
    entry: LibraryEntry,
    repository: LibraryRepository,
    history: WatchHistory,
    states: Map<String, WatchState>,
    onOpenInfo: (InfoTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    suspend fun videos(folder: LibraryFolder) = (repository.cached(folder) ?: repository.load(folder)).listing.videos
    when (entry) {
        is LibraryEntry.Group -> {
            val progress = collectionProgress(entry, repository, states)
            WatchMenu(
                entry.collection.name,
                history,
                canMarkWatched = !progress.complete,
                canMarkUnwatched = entry.folders.any { WatchProgress.anyUnder(it.url.toString(), states) },
                canClearResume = false,
                videos = { entry.folders.flatMap { videos(it) }.map { it.url } },
                onDismiss = onDismiss,
                onInfo = { onOpenInfo(InfoTarget.Collection(entry)) },
            )
        }
        is LibraryEntry.Single -> {
            val item = repository.cached(entry.folder)
            if (item?.isSeries == true) {
                WatchMenu(
                    item.title,
                    history,
                    canMarkWatched = true,
                    canMarkUnwatched = WatchProgress.anyUnder(entry.folder.url.toString(), states),
                    canClearResume = false,
                    videos = { Season.of(item.listing).flatMap { repository.videos(it) }.map { it.url } },
                    onDismiss = onDismiss,
                    onInfo = { onOpenInfo(InfoTarget.Series(entry.folder)) },
                )
            } else {
                val state = WatchProgress.movie(item?.listing?.videos.orEmpty(), states)
                WatchMenu(
                    item?.title ?: entry.folder.title,
                    history,
                    canMarkWatched = state?.watched != true,
                    canMarkUnwatched = state != null,
                    canClearResume = state?.resumeFraction != null,
                    videos = { videos(entry.folder).map { it.url } },
                    onDismiss = onDismiss,
                    onInfo = { onOpenInfo(InfoTarget.Movie(entry.folder)) },
                )
            }
        }
    }
}

/** The poster, or [title] on a plain background when there is none (yet). */
@Composable
internal fun Poster(url: HttpUrl?, title: String, modifier: Modifier = Modifier) {
    Box(
        modifier.aspectRatio(POSTER_RATIO).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(8.dp),
        )
        if (url != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(url.toString()).crossfade(true).build(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * The fanart behind the screen, darkened towards the text. [reveal] (0 to 1,
 * read while drawing) shows it brighter and less darkened.
 */
@Composable
internal fun BoxScope.Backdrop(url: HttpUrl?, reveal: () -> Float = { 0f }) {
    if (url != null) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(url.toString()).crossfade(true).build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().graphicsLayer { alpha = 0.5f + 0.5f * reveal() },
        )
    }
    val background = MaterialTheme.colorScheme.background
    Box(
        Modifier.matchParentSize().graphicsLayer { alpha = 1f - 0.6f * reveal() }.background(
            Brush.horizontalGradient(0f to background, 0.7f to background.copy(alpha = 0.4f), 1f to Color.Transparent),
        ),
    )
}

/**
 * "1999 · ★ 8.4 · 2 h 19 min · Drama, Thriller · R · 4K HDR10", or for a series
 * "2015–2022 · ★ 8.5 · Drama, Mystery · TV-14", then [extra].
 */
internal fun metaLine(item: LibraryItem?, folder: LibraryFolder, vararg extra: String?): String {
    val m = item?.metadata
    val year = item?.year ?: folder.year
    val endYear = m?.endDate?.take(4)?.toIntOrNull()
    val years = when {
        year == null -> null
        item?.isSeries == true && endYear != null && endYear != year -> "$year–$endYear"
        item?.isSeries == true && m?.status.equals("Continuing", ignoreCase = true) -> "$year–"
        else -> year.toString()
    }
    return (
        listOf(
            years,
            m?.rating?.let { "★ %.1f".format(it) },
            m?.runtimeMinutes?.let { formatDuration(it * 60) },
            m?.genres?.takeIf { it.isNotEmpty() }?.take(3)?.joinToString(),
            m?.certification,
            m?.videoFormat,
        ) + extra
        ).filterNotNull().joinToString(" · ")
}

/** "2 h 19 min", "45 min" */
internal fun formatDuration(seconds: Int): String {
    val minutes = (seconds + 30) / 60
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

/** "Dec 14, 2015" (device locale) from an ISO date, or null. */
internal fun formatDate(iso: String?): String? = try {
    iso?.let { LocalDate.parse(it.take(10)).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
} catch (_: DateTimeParseException) {
    null
}

/**
 * Spotlight: when focus has rested on one item ([focused]) for a while, other
 * items fade out and the backdrop brightens. Returns the fade, 0 to 1; read
 * it only in graphics layers (`graphicsLayer { alpha = ... }`), so it does not
 * recompose the list each frame. Off while [active] is false.
 */
@Composable
internal fun rememberSpotlight(focused: Any?, active: Boolean): State<Float> {
    var spotlight by remember { mutableStateOf(false) }
    LaunchedEffect(focused, active) {
        spotlight = false
        if (!active || focused == null) return@LaunchedEffect
        delay(SPOTLIGHT_DELAY_MS)
        spotlight = true
    }
    return animateFloatAsState(if (spotlight) 1f else 0f, tween(SPOTLIGHT_FADE_MS), label = "spotlight")
}

/** Alpha of an item that is not in the spotlight. */
internal fun dimmedAlpha(fade: Float): Float = 1f - SPOTLIGHT_DIM * fade

/** Room around focusable cards for their focus scale and border. */
internal val FOCUS_ROOM = 12.dp

/**
 * Lets a list draw [room] beyond its slot on every side, for content padding
 * that keeps focused cards unclipped while the items stay aligned with the
 * rest of the screen.
 */
internal fun Modifier.bleed(room: Dp): Modifier = layout { measurable, constraints ->
    val extra = (room * 2).roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth,
            maxHeight = if (constraints.hasBoundedHeight) constraints.maxHeight + extra else constraints.maxHeight,
        ),
    )
    layout(placeable.width - extra, placeable.height - extra) { placeable.place(-room.roundToPx(), -room.roundToPx()) }
}

/** [value], once it has stayed the same for a moment (the first value at once). */
@Composable
internal fun <T> rememberSettled(value: T, delayMs: Long = DETAILS_DELAY_MS): T {
    var settled by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (settled != null) delay(delayMs)
        settled = value
    }
    return settled
}

private const val COLUMNS = 7
private const val POSTER_RATIO = 2f / 3f
private const val DETAILS_DELAY_MS = 300L

/** Metadata loads at a time when a grid needs all of it (collections). */
private const val PARALLEL_LOADS = 6
private const val SPOTLIGHT_DELAY_MS = 2_500L
private const val SPOTLIGHT_FADE_MS = 600

/** How far the other posters fade in the spotlight. */
private const val SPOTLIGHT_DIM = 0.9f
private val DETAILS_HEIGHT = 150.dp
