package io.github.mads256h.nfvid.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import io.github.mads256h.nfvid.AppContainer
import io.github.mads256h.nfvid.data.MediaSource
import okhttp3.HttpUrl

private data object SourcesKey
private data object AddSourceKey
private data class BrowseKey(val source: MediaSource, val url: HttpUrl)
private data class PlayerKey(val url: HttpUrl, val title: String)

@Composable
fun NfvidApp(container: AppContainer, onExit: () -> Unit) {
    val backStack = remember { mutableStateListOf<Any>(SourcesKey) }

    fun pop() {
        // removeLast() would call List.removeLast, which only exists from API 35.
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) else onExit()
    }

    NavDisplay(
        backStack = backStack,
        onBack = ::pop,
        entryProvider = entryProvider {
            entry<SourcesKey> {
                SourcesScreen(
                    repository = container.sources,
                    onOpen = { backStack.add(BrowseKey(it, it.url)) },
                    onAdd = { backStack.add(AddSourceKey) },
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
                    onOpenFolder = { backStack.add(BrowseKey(key.source, it.url)) },
                    onOpenVideo = { backStack.add(PlayerKey(it.url, it.name)) },
                )
            }
            entry<PlayerKey> { key ->
                PlayerScreen(key.url, key.title, container.httpClient, container.playerSettings, onExit = ::pop)
            }
        },
    )
}
