package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.arr.ArrException
import io.github.mads256h.nfvid.arr.ArrKind
import io.github.mads256h.nfvid.arr.ArrRepository
import io.github.mads256h.nfvid.arr.SearchResult
import io.github.mads256h.nfvid.library.HomeContent
import io.github.mads256h.nfvid.library.LibraryFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The home screen's Search tab: searches Radarr (movies) and Sonarr (series)
 * together. A result already downloaded opens its page; any other is added
 * (after confirming) with the quality profile [ArrRepository.QUALITY_PROFILE],
 * monitored and searched for right away.
 */
@Composable
fun ColumnScope.SearchTab(
    arr: ArrRepository,
    content: HomeContent?,
    focus: ListFocus,
    takeFocus: Boolean,
    onOpenMovie: (LibraryFolder) -> Unit,
    onOpenSeries: (LibraryFolder) -> Unit,
    onSettings: () -> Unit,
) {
    val servers by arr.servers.collectAsStateWithLifecycle(initialValue = null)
    val last by arr.lastSearch.collectAsStateWithLifecycle()
    val query = rememberTextFieldState(last?.term.orEmpty())
    var searching by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // text, is error
    var confirm by remember { mutableStateOf<SearchResult?>(null) }
    var info by remember { mutableStateOf<SearchResult?>(null) }
    val scope = rememberCoroutineScope()
    val fieldFocus = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }

    if (servers?.any == false) {
        NotSetUp(takeFocus, onSettings)
        return
    }

    fun search() {
        val term = query.text.toString().trim()
        if (term.isEmpty() || searching) return
        searching = true
        message = null
        scope.launch {
            try {
                arr.search(term)
            } finally {
                searching = false
            }
        }
    }

    fun localFolder(result: SearchResult): LibraryFolder? {
        val tmdb = result.tmdbId?.toString() ?: return null
        val folders = if (result.kind == ArrKind.Radarr) content?.movies else content?.series
        return folders?.firstOrNull { it.tmdbId == tmdb }
    }

    fun open(result: SearchResult) {
        val folder = localFolder(result)
        when {
            folder != null -> if (result.kind == ArrKind.Radarr) onOpenMovie(folder) else onOpenSeries(folder)
            result.inArr -> info = result
            else -> confirm = result
        }
    }

    val results = last?.results
    val all = remember(results) { results?.let { it.movies + it.series }.orEmpty() }
    val keys = remember(all) { all.map { it.key } }
    val focused = all.firstOrNull { it.key == focus.focusedKey } ?: all.firstOrNull()
    InitialFocus(fieldFocus, ready = takeFocus && servers != null && all.isEmpty())
    InitialFocus(focus.requester, ready = takeFocus && all.isNotEmpty())

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val colors = MaterialTheme.colorScheme
        BasicTextField(
            state = query,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { search() },
            textStyle = MaterialTheme.typography.titleMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier
                .weight(1f)
                .focusRequester(fieldFocus)
                .onFocusChanged { fieldFocused = it.isFocused },
            decorator = { field ->
                Box(
                    Modifier
                        .border(
                            width = if (fieldFocused) 2.dp else 1.dp,
                            color = if (fieldFocused) colors.primary else colors.border,
                            shape = MaterialTheme.shapes.small,
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (query.text.isEmpty()) {
                        Text("Movie or series title", style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                    }
                    field()
                }
            },
        )
        Button(onClick = ::search, enabled = !searching) { Text("Search") }
    }

    val status = when {
        searching -> "Searching…" to false
        message != null -> message
        results != null && results.errors.isNotEmpty() -> results.errors.joinToString(" · ") to true
        else -> null
    }
    status?.let { (text, error) ->
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }

    if (results == null) return
    if (all.isEmpty()) {
        Text("Nothing found for \"${last?.term}\"", style = MaterialTheme.typography.titleMedium)
        return
    }
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        // The rows bleed into the padding on every side, so a focused (enlarged) card is not cut off.
        LazyColumn(
            Modifier.weight(0.62f).bleed(FOCUS_ROOM),
            contentPadding = PaddingValues(vertical = FOCUS_ROOM),
        ) {
            for ((label, list) in listOf("Movies" to results.movies, "Series" to results.series)) {
                if (list.isEmpty()) continue
                item(key = "header:$label") {
                    Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = FOCUS_ROOM))
                }
                item(key = "row:$label") {
                    LazyRow(
                        contentPadding = PaddingValues(FOCUS_ROOM),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(list, key = { it.key }) { result ->
                            ResultCard(
                                result,
                                downloaded = localFolder(result) != null,
                                onClick = { open(result) },
                                modifier = with(focus) { Modifier.trackFocus(result.key, keys) },
                            )
                        }
                    }
                }
            }
        }
        focused?.let { ResultDetails(it, localFolder(it) != null, Modifier.weight(0.38f)) }
    }

    confirm?.let { result ->
        ConfirmDialog(
            title = "Add ${result.displayTitle}?",
            text = "${result.kind.label} adds it with the quality profile \"${ArrRepository.QUALITY_PROFILE}\" and " +
                (if (result.kind == ArrKind.Radarr) "searches for it" else "searches for all episodes") +
                " right away. Its downloads show under Downloads.",
            confirmLabel = "Add",
            onConfirm = {
                confirm = null
                message = "Adding ${result.displayTitle}…" to false
                scope.launch {
                    message = try {
                        arr.add(result)
                        "Added ${result.displayTitle}: ${result.kind.label} is searching for it" to false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ArrException) {
                        "Could not add ${result.displayTitle}: ${e.message}" to true
                    }
                }
            },
            onDismiss = { confirm = null },
        )
    }
    info?.let { result ->
        OptionsDialog(
            title = "${result.displayTitle} is in ${result.kind.label}",
            options = listOf("OK" to { info = null }),
            onDismiss = { info = null },
        )
    }
}

/** Shown in Search and Downloads until a Sonarr or Radarr address is set. */
@Composable
internal fun NotSetUp(takeFocus: Boolean, onSettings: () -> Unit) {
    val requester = remember { FocusRequester() }
    Text("Sonarr and Radarr are not set up", style = MaterialTheme.typography.titleMedium)
    Text(
        "Add their addresses in Settings to search for movies and series and to see the download queue.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(onClick = onSettings, modifier = Modifier.focusRequester(requester)) { Text("Settings") }
    InitialFocus(requester, ready = takeFocus)
}

@Composable
private fun ResultCard(result: SearchResult, downloaded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier.width(RESULT_WIDTH)) {
        Box {
            Poster(result.poster, result.displayTitle, Modifier.fillMaxSize())
            val badge = when {
                downloaded -> "In library"
                result.inArr -> "In ${result.kind.label}"
                else -> null
            }
            if (badge != null) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.75f))
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun ResultDetails(result: SearchResult, downloaded: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(result.displayTitle, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(if (result.kind == ArrKind.Radarr) "Movie" else "Series", result.details).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            when {
                downloaded -> "In your library. OK opens it."
                result.inArr && result.downloaded -> "Downloaded by ${result.kind.label}, not in your sources."
                result.inArr -> "In ${result.kind.label}, not downloaded yet."
                else -> "OK adds it to ${result.kind.label}."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        result.overview?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val RESULT_WIDTH = 100.dp
