package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import io.github.mads256h.nfvid.AppContainer
import io.github.mads256h.nfvid.arr.ArrKind
import io.github.mads256h.nfvid.data.LanguageKind
import io.github.mads256h.nfvid.data.MediaSource
import io.github.mads256h.nfvid.library.LibraryEntry
import io.github.mads256h.nfvid.library.LibraryFolder
import io.github.mads256h.nfvid.library.Season
import okhttp3.HttpUrl

private data object HomeKey
private data object AddSourceKey
private data class BrowseKey(val source: MediaSource, val url: HttpUrl, val raw: Boolean = false)
private data class MovieKey(val source: MediaSource, val folder: LibraryFolder)
private data class CollectionKey(val source: MediaSource, val group: LibraryEntry.Group)
private data class SeriesKey(val source: MediaSource, val folder: LibraryFolder)
private data class SeasonKey(val source: MediaSource, val series: LibraryFolder, val season: Season)
private data class InfoKey(val target: InfoTarget)
private data class PlayerKey(val url: HttpUrl, val title: String, val fromStart: Boolean = false)
private data object SettingsKey
private data class ArrServerKey(val kind: ArrKind)
private data class LanguagesKey(val kind: LanguageKind)
private data class LanguagePickerKey(val kind: LanguageKind)

@Composable
fun NfvidApp(container: AppContainer, onExit: () -> Unit, playUrl: HttpUrl? = null) {
    val backStack = remember {
        mutableStateListOf<Any>(HomeKey).apply {
            if (playUrl != null) add(PlayerKey(playUrl, playUrl.pathSegments.last(), fromStart = true))
        }
    }

    val sources by container.sources.sources.collectAsStateWithLifecycle(initialValue = emptyList())

    // Updates the library from the server when the app starts or comes back
    // (HomeLibrary.sync skips a recent update), and when the sources change.
    val loadedSources by container.sources.sources.collectAsStateWithLifecycle(initialValue = null)
    LifecycleStartEffect(loadedSources) {
        loadedSources?.let(container.home::sync)
        onStopOrDispose {}
    }

    // The source a library folder belongs to (the innermost one containing it),
    // for the folder paths of "Browse files". The home screen combines them all.
    fun sourceOf(url: HttpUrl): MediaSource {
        val text = url.toString()
        return sources.filter { text.startsWith(it.url.toString()) }.maxByOrNull { it.url.toString().length }
            ?: MediaSource(url.newBuilder().encodedPath("/").build())
    }

    fun pop() {
        // removeLast() would call List.removeLast, which only exists from API 35.
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onExit()
    }

    Box(Modifier.fillMaxSize()) {
        NavDisplay(
            backStack = backStack,
            onBack = ::pop,
            entryProvider = entryProvider {
                entry<HomeKey> {
                    HomeScreen(
                        sources = container.sources,
                        home = container.home,
                        library = container.library,
                        syncStatus = container.syncStatus,
                        arr = container.arr,
                        history = container.history,
                        onOpenSource = { backStack.add(BrowseKey(it, it.url, raw = true)) },
                        onAddSource = { backStack.add(AddSourceKey) },
                        onSettings = { backStack.add(SettingsKey) },
                        onOpenMovie = { backStack.add(MovieKey(sourceOf(it.url), it)) },
                        onOpenSeries = { backStack.add(SeriesKey(sourceOf(it.url), it)) },
                        onOpenCollection = { backStack.add(CollectionKey(sourceOf(it.folders.first().url), it)) },
                        onOpenInfo = { backStack.add(InfoKey(it)) },
                        onOpenFolder = { backStack.add(BrowseKey(sourceOf(it), it)) },
                    )
                }
                entry<AddSourceKey> {
                    AddSourceScreen(container.sources, container.directories, onDone = ::pop)
                }
                entry<BrowseKey> { key ->
                    BrowseScreen(
                        source = key.source,
                        url = key.url,
                        repository = container.directories,
                        library = container.library,
                        history = container.history,
                        raw = key.raw,
                        onOpenFolder = { backStack.add(BrowseKey(key.source, it, key.raw)) },
                        onOpenVideo = { backStack.add(PlayerKey(it.url, it.name)) },
                        onOpenMovie = { backStack.add(MovieKey(key.source, it)) },
                        onOpenSeries = { backStack.add(SeriesKey(key.source, it)) },
                        onOpenCollection = { backStack.add(CollectionKey(key.source, it)) },
                        onOpenInfo = { backStack.add(InfoKey(it)) },
                        onBrowseFiles = { backStack.add(BrowseKey(key.source, key.url, raw = true)) },
                    )
                }
                entry<CollectionKey> { key ->
                    LibraryGrid(
                        title = key.group.collection.name,
                        folders = key.group.folders,
                        repository = container.library,
                        history = container.history,
                        focus = rememberListFocus(ready = true),
                        groupCollections = false,
                        onOpenMovie = { backStack.add(MovieKey(sourceOf(it.url), it)) },
                        onOpenSeries = { backStack.add(SeriesKey(sourceOf(it.url), it)) },
                        onOpenCollection = {},
                        onOpenInfo = { backStack.add(InfoKey(it)) },
                        onOpenFolder = { backStack.add(BrowseKey(sourceOf(it), it)) },
                        onBrowseFiles = null,
                    )
                }
                entry<SeriesKey> { key ->
                    SeriesScreen(
                        folder = key.folder,
                        repository = container.library,
                        history = container.history,
                        onOpenSeason = { backStack.add(SeasonKey(key.source, key.folder, it)) },
                        onOpenInfo = { backStack.add(InfoKey(it)) },
                        onBrowseFiles = { backStack.add(BrowseKey(key.source, key.folder.url, raw = true)) },
                    )
                }
                entry<SeasonKey> { key ->
                    SeasonScreen(
                        series = key.series,
                        season = key.season,
                        repository = container.library,
                        history = container.history,
                        onPlay = { episode, title, fromStart -> backStack.add(PlayerKey(episode.video.url, title, fromStart)) },
                        onOpenInfo = { backStack.add(InfoKey(it)) },
                        onBrowseFiles = { backStack.add(BrowseKey(key.source, key.season.url, raw = true)) },
                    )
                }
                entry<MovieKey> { key ->
                    MovieScreen(
                        folder = key.folder,
                        repository = container.library,
                        history = container.history,
                        onPlay = { video, title, fromStart -> backStack.add(PlayerKey(video.url, title, fromStart)) },
                        onBrowseFiles = { backStack.add(BrowseKey(key.source, key.folder.url, raw = true)) },
                    )
                }
                entry<InfoKey> { key ->
                    InfoScreen(key.target, container.library, container.directories, container.history)
                }
                entry<PlayerKey> { key ->
                    PlayerScreen(
                        key.url,
                        key.title,
                        container.httpClient,
                        container.playerSettings,
                        container.history,
                        fromStart = key.fromStart,
                        onExit = ::pop,
                    )
                }
                entry<SettingsKey> {
                    SettingsScreen(
                        container.playerSettings,
                        container.arr,
                        onOpenLanguages = { backStack.add(LanguagesKey(it)) },
                        onOpenServer = { backStack.add(ArrServerKey(it)) },
                    )
                }
                entry<ArrServerKey> { key ->
                    ArrServerScreen(key.kind, container.arr, onDone = ::pop)
                }
                entry<LanguagesKey> { key ->
                    LanguagesScreen(key.kind, container.playerSettings, onAdd = { backStack.add(LanguagePickerKey(key.kind)) })
                }
                entry<LanguagePickerKey> { key ->
                    LanguagePickerScreen(key.kind, container.playerSettings, onDone = ::pop)
                }
            },
        )
        // Not over the video.
        if (backStack.lastOrNull() !is PlayerKey) {
            SyncIndicator(
                container.syncStatus,
                Modifier.align(Alignment.TopEnd).padding(horizontal = 48.dp, vertical = 27.dp),
            )
        }
    }
}
