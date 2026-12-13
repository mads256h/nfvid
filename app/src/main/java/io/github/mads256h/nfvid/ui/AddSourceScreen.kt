package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.data.SourceRepository
import io.github.mads256h.nfvid.data.parseSourceUrl
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

private sealed interface AddStatus {
    data object Idle : AddStatus
    data object Checking : AddStatus
    data class Failed(val message: String, val url: HttpUrl?) : AddStatus
}

/**
 * Asks for a source URL, checks that it can be listed and saves it. If the
 * check fails the source can still be added, e.g. for a server that is off.
 */
@Composable
fun AddSourceScreen(
    sources: SourceRepository,
    directories: DirectoryRepository,
    onDone: () -> Unit,
) {
    val text = rememberTextFieldState("http://")
    var status by remember { mutableStateOf<AddStatus>(AddStatus.Idle) }
    var fieldFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fieldFocus = remember { FocusRequester() }

    fun save(url: HttpUrl) {
        scope.launch {
            sources.add(url)
            onDone()
        }
    }

    fun submit() {
        if (status == AddStatus.Checking) return
        val url = parseSourceUrl(text.text.toString())
        if (url == null) {
            status = AddStatus.Failed("Not a valid http:// or https:// URL", null)
            return
        }
        status = AddStatus.Checking
        scope.launch {
            try {
                directories.fetch(url)
            } catch (e: BrowseException) {
                status = AddStatus.Failed(e.message, url)
                return@launch
            }
            sources.add(url)
            onDone()
        }
    }

    LaunchedEffect(Unit) { fieldFocus.requestFocus() }

    TvScreen {
        Text("Add media source", style = MaterialTheme.typography.headlineMedium)
        Text(
            "URL of an HTTP directory listing, e.g. http://server.lan/videos/",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val colors = MaterialTheme.colorScheme
        BasicTextField(
            state = text,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = { submit() },
            textStyle = MaterialTheme.typography.titleMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier
                .fillMaxWidth()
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
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) { field() }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = ::submit, enabled = status != AddStatus.Checking) { Text("Add") }
            val failedUrl = (status as? AddStatus.Failed)?.url
            if (failedUrl != null) {
                OutlinedButton(onClick = { save(failedUrl) }) { Text("Add anyway") }
            }
        }
        when (val s = status) {
            AddStatus.Checking -> Text("Checking…", style = MaterialTheme.typography.bodyMedium)
            is AddStatus.Failed -> Text(
                s.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            AddStatus.Idle -> Unit
        }
    }
}
