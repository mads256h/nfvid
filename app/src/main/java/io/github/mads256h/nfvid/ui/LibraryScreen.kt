package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import io.github.mads256h.nfvid.library.LibraryItem
import io.github.mads256h.nfvid.library.LibraryRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

/**
 * A library folder (movies or series named with id tags) as a poster grid.
 * The focused item's fanart, title and plot fill the top of the screen.
 * "Browse files" (above the grid) shows the plain file list instead.
 */
@Composable
fun LibraryGrid(
    title: String,
    folders: List<LibraryFolder>,
    repository: LibraryRepository,
    focus: ListFocus,
    onOpenMovie: (LibraryFolder) -> Unit,
    onOpenFolder: (HttpUrl) -> Unit,
    onBrowseFiles: () -> Unit,
) {
    val keys = remember(folders) { folders.map { it.url.toString() } }
    val focused = folders.firstOrNull { it.url.toString() == focus.focusedKey } ?: folders.firstOrNull()
    // The backdrop and details follow focus after a short pause, so scrolling
    // quickly through the grid does not load every fanart.
    var shown by remember { mutableStateOf(focused) }
    LaunchedEffect(focused) {
        if (shown != null) delay(DETAILS_DELAY_MS)
        shown = focused
    }
    val shownItem = shown?.let { rememberLibraryItem(it, repository) }
    val scope = rememberCoroutineScope()

    fun open(folder: LibraryFolder) {
        scope.launch {
            val item = try {
                repository.load(folder)
            } catch (_: BrowseException) {
                null
            }
            if (item == null || item.isSeries) onOpenFolder(folder.url) else onOpenMovie(folder)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Backdrop(shownItem?.metadata?.fanart)
        Column(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = onBrowseFiles) { Text("Browse files") }
            }
            Details(shown, shownItem, Modifier.height(DETAILS_HEIGHT))
            LazyVerticalGrid(
                columns = GridCells.Fixed(COLUMNS),
                state = rememberLazyGridState(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                // Room for the focused card to grow.
                contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(folders, key = { it.url.toString() }) { folder ->
                    PosterCard(
                        folder,
                        rememberLibraryItem(folder, repository),
                        onClick = { open(folder) },
                        modifier = with(focus) { Modifier.trackFocus(folder.url.toString(), keys) },
                    )
                }
            }
        }
    }
}

/** A movie with its details, artwork and a Play button per video file. */
@Composable
fun MovieScreen(
    folder: LibraryFolder,
    repository: LibraryRepository,
    onPlay: (DirectoryEntry, String) -> Unit,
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
    val firstButton = remember { FocusRequester() }

    Box(Modifier.fillMaxSize()) {
        Backdrop(metadata?.fanart)
        Row(
            Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            Poster(metadata?.poster, folder.title, Modifier.width(220.dp))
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
                    val videos = item?.listing?.videos.orEmpty()
                    val playTitle = item?.let { if (it.year != null) "${it.title} (${it.year})" else it.title }
                        ?: folder.displayTitle
                    videos.forEachIndexed { i, video ->
                        Button(
                            onClick = { onPlay(video, playTitle) },
                            modifier = if (i == 0) Modifier.focusRequester(firstButton) else Modifier,
                        ) {
                            Text(if (videos.size == 1) "Play" else "Play ${video.name}", maxLines = 1)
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
private fun rememberLibraryItem(folder: LibraryFolder, repository: LibraryRepository): LibraryItem? {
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
        Text(metaLine(item, folder), style = MaterialTheme.typography.titleSmall)
        item?.metadata?.plot?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PosterCard(folder: LibraryFolder, item: LibraryItem?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier.aspectRatio(POSTER_RATIO)) {
        Poster(item?.metadata?.poster, folder.displayTitle, Modifier.fillMaxSize())
    }
}

/** The poster, or [title] on a plain background when there is none (yet). */
@Composable
private fun Poster(url: HttpUrl?, title: String, modifier: Modifier = Modifier) {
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

/** The fanart behind the screen, darkened towards the text. */
@Composable
private fun BoxScope.Backdrop(url: HttpUrl?) {
    if (url != null) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(url.toString()).crossfade(true).build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = 0.5f,
            modifier = Modifier.matchParentSize(),
        )
    }
    val background = MaterialTheme.colorScheme.background
    Box(
        Modifier.matchParentSize().background(
            Brush.horizontalGradient(0f to background, 0.7f to background.copy(alpha = 0.4f), 1f to Color.Transparent),
        ),
    )
}

/** "1999 · ★ 8.4 · 2 h 19 min · Drama, Thriller · R" */
private fun metaLine(item: LibraryItem?, folder: LibraryFolder): String {
    val m = item?.metadata
    return listOfNotNull(
        (item?.year ?: folder.year)?.toString(),
        m?.rating?.let { "★ %.1f".format(it) },
        m?.runtimeMinutes?.let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" },
        m?.genres?.takeIf { it.isNotEmpty() }?.take(3)?.joinToString(),
        m?.certification,
        if (item?.isSeries == true) "Series" else null,
    ).joinToString(" · ")
}

private const val COLUMNS = 7
private const val POSTER_RATIO = 2f / 3f
private const val DETAILS_DELAY_MS = 300L
private val DETAILS_HEIGHT = 150.dp
