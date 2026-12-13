package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.R
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.data.MediaSource
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.library.LibraryEntry
import io.github.mads256h.nfvid.library.LibraryFolder
import io.github.mads256h.nfvid.library.LibraryRepository
import okhttp3.HttpUrl

private sealed interface BrowseState {
    data object Loading : BrowseState
    data class Loaded(
        val listing: DirectoryListing,
        val refreshing: Boolean = false,
        val refreshError: String? = null,
    ) : BrowseState
    data class Failed(val message: String) : BrowseState
}

/**
 * One folder of a source. A cached listing is shown at once and refreshed in
 * the background, so going back up the tree is instant.
 */
@Composable
fun BrowseScreen(
    source: MediaSource,
    url: HttpUrl,
    repository: DirectoryRepository,
    library: LibraryRepository,
    history: WatchHistory,
    /** Show the plain file list even for a library folder. */
    raw: Boolean,
    onOpenFolder: (HttpUrl) -> Unit,
    onOpenVideo: (DirectoryEntry) -> Unit,
    onOpenMovie: (LibraryFolder) -> Unit,
    onOpenSeries: (LibraryFolder) -> Unit,
    onOpenCollection: (LibraryEntry.Group) -> Unit,
    onOpenInfo: (InfoTarget) -> Unit,
    onBrowseFiles: () -> Unit,
) {
    var reloads by remember { mutableIntStateOf(0) }
    val state by produceState<BrowseState>(BrowseState.Loading, url, reloads) {
        val cached = repository.cached(url)
        value = if (cached != null) BrowseState.Loaded(cached, refreshing = true) else BrowseState.Loading
        value = try {
            BrowseState.Loaded(repository.fetch(url))
        } catch (e: BrowseException) {
            if (cached != null) BrowseState.Loaded(cached, refreshError = e.message) else BrowseState.Failed(e.message)
        }
    }
    val focus = rememberListFocus(ready = state is BrowseState.Loaded)
    val listing = (state as? BrowseState.Loaded)?.listing
    val libraryFolders = remember(listing, raw) { listing?.takeUnless { raw }?.let(LibraryFolder::libraryOf) }
    if (libraryFolders != null) {
        LibraryGrid(
            title = source.displayName + relativePath(source, url),
            folders = libraryFolders,
            repository = library,
            history = history,
            focus = focus,
            groupCollections = true,
            onOpenMovie = onOpenMovie,
            onOpenSeries = onOpenSeries,
            onOpenCollection = onOpenCollection,
            onOpenInfo = onOpenInfo,
            onOpenFolder = onOpenFolder,
            onBrowseFiles = onBrowseFiles,
        )
        return
    }

    TvScreen {
        Text(
            source.displayName + relativePath(source, url),
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
        when (val s = state) {
            BrowseState.Loading -> Text("Loading…")
            is BrowseState.Failed -> {
                Text("Could not list this folder: ${s.message}", color = MaterialTheme.colorScheme.error)
                val retryFocus = remember { FocusRequester() }
                Button(onClick = { reloads++ }, modifier = Modifier.focusRequester(retryFocus)) { Text("Retry") }
                InitialFocus(retryFocus)
            }
            is BrowseState.Loaded -> {
                s.refreshError?.let {
                    Text("Could not refresh, showing cached contents: $it", color = MaterialTheme.colorScheme.error)
                }
                Listing(s.listing, focus, { onOpenFolder(it.url) }, onOpenVideo)
            }
        }
    }
}

@Composable
private fun Listing(
    listing: DirectoryListing,
    focus: ListFocus,
    onOpenFolder: (DirectoryEntry) -> Unit,
    onOpenVideo: (DirectoryEntry) -> Unit,
) {
    val hidden = listing.otherFileCount
    val hiddenNote = when (hidden) {
        0 -> null
        1 -> "1 file that is not a video is hidden"
        else -> "$hidden files that are not videos are hidden"
    }
    if (listing.folders.isEmpty() && listing.videos.isEmpty()) {
        Text("No folders or videos here")
        hiddenNote?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val keys = remember(listing) { (listing.folders + listing.videos).map { it.url.toString() } }
    LazyColumn(state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(listing.folders, key = { it.url.toString() }) { entry ->
            EntryItem(entry, R.drawable.ic_folder, focus, keys) { onOpenFolder(entry) }
        }
        items(listing.videos, key = { it.url.toString() }) { entry ->
            EntryItem(entry, R.drawable.ic_movie, focus, keys) { onOpenVideo(entry) }
        }
        if (hiddenNote != null) {
            item(key = "hidden") {
                Text(hiddenNote, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EntryItem(
    entry: DirectoryEntry,
    icon: Int,
    focus: ListFocus,
    keys: List<String>,
    onClick: () -> Unit,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        headlineContent = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        modifier = with(focus) { Modifier.trackFocus(entry.url.toString(), keys) },
    )
}

/** "/Show/Season 1" for a folder below the source root, "" for the root. */
private fun relativePath(source: MediaSource, url: HttpUrl): String {
    val depth = source.url.pathSegments.size - 1
    return url.pathSegments.drop(depth).filter { it.isNotEmpty() }.joinToString("") { "/$it" }
}
