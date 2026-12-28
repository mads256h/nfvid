package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.arr.ArrKind
import io.github.mads256h.nfvid.arr.ArrRepository
import io.github.mads256h.nfvid.arr.Download
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.time.Duration

/**
 * The home screen's Downloads tab: the Sonarr and Radarr download queues,
 * refreshed every few seconds while shown. Read only.
 */
@Composable
fun ColumnScope.DownloadsTab(arr: ArrRepository, focus: ListFocus, takeFocus: Boolean, onSettings: () -> Unit) {
    val servers by arr.servers.collectAsStateWithLifecycle(initialValue = null)
    val queue by arr.lastQueue.collectAsStateWithLifecycle()
    if (servers?.any == false) {
        NotSetUp(takeFocus, onSettings)
        return
    }
    LaunchedEffect(servers) {
        if (servers == null) return@LaunchedEffect
        while (true) {
            arr.queue()
            delay(REFRESH_MS)
        }
    }
    val current = queue
    val keys = current?.downloads.orEmpty().map { it.key }
    InitialFocus(focus.requester, ready = takeFocus && keys.isNotEmpty())

    current?.errors?.takeIf { it.isNotEmpty() }?.let {
        Text(it.joinToString(" · "), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    when {
        current == null -> Text("Loading…", style = MaterialTheme.typography.titleMedium)

        current.downloads.isEmpty() && current.errors.isEmpty() ->
            Text("Nothing is downloading", style = MaterialTheme.typography.titleMedium)

        else -> LazyColumn(state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(current.downloads, key = { it.key }) { download ->
                DownloadItem(download, with(focus) { Modifier.trackFocus(download.key, keys) })
            }
        }
    }
}

@Composable
private fun DownloadItem(download: Download, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    // The focused row is light: the theme's (light) error red is unreadable on it.
    val error = if (focused) FOCUSED_ERROR else colors.error
    ListItem(
        selected = false,
        onClick = {},
        headlineContent = { Text(download.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    listOfNotNull(
                        if (download.kind == ArrKind.Radarr) "Movie" else "Series",
                        download.episodes,
                        download.quality,
                        download.client,
                    ).joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ProgressBar(download.progress, if (download.problem) error else null)
                Text(sizeLine(download), maxLines = 1)
                download.release?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                download.messages.take(MAX_MESSAGES).forEach {
                    Text(it, color = error, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (download.messages.size > MAX_MESSAGES) {
                    Text("and ${download.messages.size - MAX_MESSAGES} more", color = error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        leadingContent = { Poster(download.poster, download.title, Modifier.width(56.dp)) },
        trailingContent = {
            Text(
                download.status,
                style = MaterialTheme.typography.titleSmall,
                color = if (download.problem) error else LocalContentColor.current,
            )
        },
        modifier = modifier.onFocusChanged { focused = it.hasFocus },
    )
}

@Composable
private fun ProgressBar(progress: Float, problemColor: Color?) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(LocalContentColor.current.copy(alpha = 0.2f)),
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress)
                .background(problemColor ?: LocalContentColor.current),
        )
    }
}

/** "12.3 GB of 23.7 GB · 52 % · 1 h 20 min left" */
private fun sizeLine(download: Download): String {
    val done = download.sizeBytes - download.leftBytes
    return listOfNotNull(
        if (download.leftBytes > 0) "${formatBytes(done)} of ${formatBytes(download.sizeBytes)}" else formatBytes(download.sizeBytes),
        "${(download.progress * 100).roundToInt()} %",
        download.timeLeft?.takeIf { download.leftBytes > 0 }?.let { "${formatTimeLeft(it)} left" },
    ).joinToString(" · ")
}

private fun formatTimeLeft(duration: Duration): String {
    val minutes = duration.inWholeMinutes
    return when {
        minutes < 1 -> "< 1 min"
        minutes < 60 -> "$minutes min"
        minutes < 24 * 60 -> "${minutes / 60} h ${minutes % 60} min"
        else -> "${minutes / (24 * 60)} d ${minutes / 60 % 24} h"
    }
}

private const val REFRESH_MS = 5_000L
private const val MAX_MESSAGES = 3
private val FOCUSED_ERROR = Color(0xFFB3261E)
