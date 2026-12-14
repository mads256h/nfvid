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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import io.github.mads256h.nfvid.arr.ArrException
import io.github.mads256h.nfvid.arr.ArrKind
import io.github.mads256h.nfvid.arr.ArrRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

private sealed interface ServerStatus {
    data object Idle : ServerStatus
    data object Checking : ServerStatus
    data class Failed(val message: String, val url: HttpUrl?) : ServerStatus
}

/**
 * The address of the Sonarr or Radarr server ([kind]). It is checked (the API
 * key comes from the server itself) before saving; it can be saved anyway,
 * or removed.
 */
@Composable
fun ArrServerScreen(kind: ArrKind, arr: ArrRepository, onDone: () -> Unit) {
    val current by produceState<HttpUrl?>(null) { value = arr.servers.first()[kind] }
    val text = rememberTextFieldState("http://")
    var loaded by remember { mutableStateOf(false) }
    if (!loaded && current != null) {
        text.edit { replace(0, length, current.toString()) }
        loaded = true
    }
    var status by remember { mutableStateOf<ServerStatus>(ServerStatus.Idle) }
    var fieldFocused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fieldFocus = remember { FocusRequester() }

    fun save(url: HttpUrl?) {
        scope.launch {
            arr.setServer(kind, url)
            onDone()
        }
    }

    fun submit() {
        if (status == ServerStatus.Checking) return
        val url = arr.parseServerUrl(text.text.toString())
        if (url == null) {
            status = ServerStatus.Failed("Not a valid http:// or https:// URL", null)
            return
        }
        status = ServerStatus.Checking
        scope.launch {
            try {
                arr.client(kind, url).version()
            } catch (e: ArrException) {
                status = ServerStatus.Failed(e.message, url)
                return@launch
            }
            save(url)
        }
    }

    InitialFocus(fieldFocus)

    TvScreen {
        Text(kind.label, style = MaterialTheme.typography.headlineMedium)
        Text(
            "Address of ${kind.label}, e.g. http://server.lan/arr/${kind.label.lowercase()}/. The API key is read from " +
                "the server, which needs authentication off for local addresses.",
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
            Button(onClick = ::submit, enabled = status != ServerStatus.Checking) { Text("Save") }
            val failedUrl = (status as? ServerStatus.Failed)?.url
            if (failedUrl != null) OutlinedButton(onClick = { save(failedUrl) }) { Text("Save anyway") }
            if (current != null) OutlinedButton(onClick = { save(null) }) { Text("Remove") }
        }
        when (val s = status) {
            ServerStatus.Checking -> Text("Checking…", style = MaterialTheme.typography.bodyMedium)
            is ServerStatus.Failed -> Text(s.message, style = MaterialTheme.typography.bodyMedium, color = colors.error)
            ServerStatus.Idle -> Unit
        }
    }
}
