package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.arr.ArrRepository
import io.github.mads256h.nfvid.data.MediaSource
import io.github.mads256h.nfvid.data.SourceRepository
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.library.HomeContent
import io.github.mads256h.nfvid.library.HomeLibrary
import io.github.mads256h.nfvid.library.LibraryEntry
import io.github.mads256h.nfvid.library.LibraryFolder
import io.github.mads256h.nfvid.library.LibraryRepository
import okhttp3.HttpUrl

enum class HomeTab(val label: String) {
    Movies("Movies"), Series("Series"), Search("Search"), Downloads("Downloads"), Files("Files"),
}

private sealed interface HomeState {
    data class Loading(val done: Int, val total: Int) : HomeState
    data class Loaded(val content: HomeContent) : HomeState
}

/**
 * The start screen: the movies and the series of all sources, each as one
 * poster grid, searching Sonarr / Radarr, their download queue, and "Files"
 * with the sources themselves (plain file lists), adding a source and the
 * settings. Cached listings are shown at once and
 * refreshed in the background.
 */
@Composable
fun HomeScreen(
    sources: SourceRepository,
    home: HomeLibrary,
    library: LibraryRepository,
    arr: ArrRepository,
    history: WatchHistory,
    onOpenSource: (MediaSource) -> Unit,
    onAddSource: () -> Unit,
    onSettings: () -> Unit,
    onOpenMovie: (LibraryFolder) -> Unit,
    onOpenSeries: (LibraryFolder) -> Unit,
    onOpenCollection: (LibraryEntry.Group) -> Unit,
    onOpenInfo: (InfoTarget) -> Unit,
    onOpenFolder: (HttpUrl) -> Unit,
) {
    val sourceList by sources.sources.collectAsStateWithLifecycle(initialValue = null)
    val state by produceState<HomeState>(HomeState.Loading(0, 0), sourceList) {
        val list = sourceList ?: return@produceState
        val cached = home.hasCached(list)
        value = HomeState.Loaded(home.load(list, refresh = false) { done, total -> value = HomeState.Loading(done, total) })
        if (cached) value = HomeState.Loaded(home.load(list, refresh = true))
    }
    val content = (state as? HomeState.Loaded)?.content

    // The tab the user picked; until then the first one with something in it.
    var picked by rememberSaveable { mutableStateOf<HomeTab?>(null) }
    val tab = picked ?: when {
        sourceList?.isEmpty() == true -> HomeTab.Files
        content == null || content.movies.isNotEmpty() -> HomeTab.Movies
        content.series.isNotEmpty() -> HomeTab.Series
        else -> HomeTab.Files
    }
    // While the user moves along the tabs, the tab's contents must not take focus.
    var tabsFocused by remember { mutableStateOf(false) }
    val tabRequester = remember { FocusRequester() }
    val moviesFocus = rememberListFocus(ready = false)
    val seriesFocus = rememberListFocus(ready = false)
    val filesFocus = rememberListFocus(ready = tab == HomeTab.Files && !tabsFocused && sourceList != null)
    val searchFocus = rememberListFocus(ready = false)
    val downloadsFocus = rememberListFocus(ready = false)

    // The tabs are drawn once, over the tab's contents (which leave room for
    // them): recreating them when the layout below changes would lose focus.
    var tabsHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val header: @Composable () -> Unit = { Spacer(Modifier.height(tabsHeight)) }

    val folders = when (tab) {
        HomeTab.Movies -> content?.movies
        HomeTab.Series -> content?.series
        HomeTab.Search, HomeTab.Downloads, HomeTab.Files -> null
    }
    Box(Modifier.fillMaxSize()) {
        HomeTabContent(
            tab, folders, sourceList, state, header, library, history, sources, arr, content,
            searchFocus, downloadsFocus,
            if (tab == HomeTab.Movies) moviesFocus else seriesFocus, filesFocus, tabsFocused, tabRequester,
            onOpenSource, onAddSource, onSettings, onOpenMovie, onOpenSeries, onOpenCollection, onOpenInfo, onOpenFolder,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(horizontal = 48.dp, vertical = 27.dp)
                .onSizeChanged { tabsHeight = with(density) { it.height.toDp() } },
        ) {
            TabRow(
                selectedTabIndex = tab.ordinal,
                // Entering the tabs (e.g. Up from a full-width row, whose nearest tab
                // may be another one) goes back to the current tab: focusing a tab selects it.
                modifier = Modifier
                    .onFocusChanged { tabsFocused = it.hasFocus }
                    .focusRestorer(tabRequester),
            ) {
                HomeTab.entries.forEach { entry ->
                    Tab(
                        selected = entry == tab,
                        onFocus = { picked = entry },
                        modifier = if (entry == tab) Modifier.focusRequester(tabRequester) else Modifier,
                    ) {
                        Text(entry.label, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                }
            }
            content?.failures?.takeIf { it.isNotEmpty() }?.let { failures ->
                Text(
                    failures.joinToString { (source, error) -> "Could not list ${source.displayName}: $error" },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeTabContent(
    tab: HomeTab,
    folders: List<LibraryFolder>?,
    sourceList: List<MediaSource>?,
    state: HomeState,
    header: @Composable () -> Unit,
    library: LibraryRepository,
    history: WatchHistory,
    sources: SourceRepository,
    arr: ArrRepository,
    content: HomeContent?,
    searchFocus: ListFocus,
    downloadsFocus: ListFocus,
    gridFocus: ListFocus,
    filesFocus: ListFocus,
    tabsFocused: Boolean,
    tabRequester: FocusRequester,
    onOpenSource: (MediaSource) -> Unit,
    onAddSource: () -> Unit,
    onSettings: () -> Unit,
    onOpenMovie: (LibraryFolder) -> Unit,
    onOpenSeries: (LibraryFolder) -> Unit,
    onOpenCollection: (LibraryEntry.Group) -> Unit,
    onOpenInfo: (InfoTarget) -> Unit,
    onOpenFolder: (HttpUrl) -> Unit,
) {
    if (!folders.isNullOrEmpty()) {
        LibraryGrid(
            title = tab.label,
            folders = folders,
            repository = library,
            history = history,
            focus = gridFocus,
            groupCollections = tab == HomeTab.Movies,
            onOpenMovie = onOpenMovie,
            onOpenSeries = onOpenSeries,
            onOpenCollection = onOpenCollection,
            onOpenInfo = onOpenInfo,
            onOpenFolder = onOpenFolder,
            onBrowseFiles = null,
            header = { header() },
            takeFocus = !tabsFocused,
        )
        return
    }

    TvScreen {
        header()
        val list = sourceList
        when {
            tab == HomeTab.Search ->
                SearchTab(arr, content, searchFocus, !tabsFocused, onOpenMovie, onOpenSeries, onSettings)
            tab == HomeTab.Downloads -> DownloadsTab(arr, downloadsFocus, !tabsFocused, onSettings)
            tab == HomeTab.Files -> if (list != null) {
                SourcesList(sources, list, filesFocus, onOpenSource, onAddSource, onSettings)
            }
            state is HomeState.Loading -> {
                Text(
                    if (state.total == 0) "Loading…" else "Loading… ${state.done} / ${state.total}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            else -> {
                Text(
                    if (tab == HomeTab.Movies) "No movies found" else "No series found",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "Movie and series folders named like \"Fight Club (1999) {tmdb=550}\" in a source, or in a " +
                        "folder directly inside it, show up here. Everything else is under Files.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Nothing to focus below the tabs.
                InitialFocus(tabRequester)
            }
        }
    }
}
