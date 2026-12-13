package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.R
import io.github.mads256h.nfvid.data.MediaSource
import io.github.mads256h.nfvid.data.SourceRepository
import kotlinx.coroutines.launch

private const val ADD_KEY = "add"

/** The list of media sources. Long-press a source to remove it. */
@Composable
fun SourcesScreen(
    repository: SourceRepository,
    onOpen: (MediaSource) -> Unit,
    onAdd: () -> Unit,
) {
    val sources by repository.sources.collectAsStateWithLifecycle(initialValue = null)
    var pendingRemoval by remember { mutableStateOf<MediaSource?>(null) }
    val scope = rememberCoroutineScope()
    val focus = rememberListFocus(ready = sources != null)

    TvScreen {
        Text("Media sources", style = MaterialTheme.typography.headlineMedium)
        val list = sources ?: return@TvScreen
        val keys = list.map { it.url.toString() } + ADD_KEY
        LazyColumn(state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.url.toString() }) { source ->
                ListItem(
                    selected = false,
                    onClick = { onOpen(source) },
                    onLongClick = { pendingRemoval = source },
                    headlineContent = { Text(source.displayName) },
                    supportingContent = { Text(source.url.toString()) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_storage), contentDescription = null) },
                    modifier = with(focus) { Modifier.trackFocus(source.url.toString(), keys) },
                )
            }
            item(key = ADD_KEY) {
                ListItem(
                    selected = false,
                    onClick = onAdd,
                    headlineContent = { Text("Add source") },
                    supportingContent = if (list.isEmpty()) {
                        { Text("Add an HTTP directory, e.g. http://server.lan/videos/") }
                    } else {
                        null
                    },
                    leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    modifier = with(focus) { Modifier.trackFocus(ADD_KEY, keys) },
                )
            }
        }
        if (list.isNotEmpty()) {
            Text(
                "Long-press a source to remove it",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    pendingRemoval?.let { source ->
        ConfirmDialog(
            title = "Remove ${source.displayName}?",
            text = source.url.toString(),
            confirmLabel = "Remove",
            onConfirm = {
                pendingRemoval = null
                scope.launch { repository.remove(source.url) }
            },
            onDismiss = { pendingRemoval = null },
        )
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(text, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = onConfirm) { Text(confirmLabel) }
                }
            }
        }
    }
}
