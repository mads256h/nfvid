package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp

/** Screen frame inside the TV overscan-safe area (48dp sides, 27dp top/bottom). */
@Composable
fun TvScreen(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/**
 * Remembers which item of a list last had focus (across navigation) and puts
 * focus back on it, or on the first item, once the list is shown.
 */
class ListFocus(
    private val requester: FocusRequester,
    initialKey: String?,
) {
    var focusedKey by mutableStateOf(initialKey)
        private set

    /** Attach to every focusable item of the list. */
    fun Modifier.trackFocus(key: String, keys: List<String>): Modifier {
        val target = focusedKey?.takeIf { it in keys } ?: keys.firstOrNull()
        val withRequester = if (key == target) focusRequester(requester) else this
        return withRequester.onFocusChanged { if (it.isFocused) focusedKey = key }
    }

    internal suspend fun restore() {
        withFrameNanos { } // let the lazy list lay out its items first
        try {
            requester.requestFocus()
        } catch (_: IllegalStateException) {
            // The target item is not attached (e.g. the list is empty).
        }
    }
}

/** Creates a [ListFocus] and restores focus whenever [ready] becomes true. */
@Composable
fun rememberListFocus(ready: Boolean): ListFocus {
    val focus = rememberSaveable(
        saver = Saver(
            save = { it.focusedKey },
            restore = { ListFocus(FocusRequester(), it) },
        ),
    ) { ListFocus(FocusRequester(), null) }
    LaunchedEffect(ready) { if (ready) focus.restore() }
    return focus
}
