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
import androidx.compose.ui.platform.LocalWindowInfo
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
class ListFocus(val requester: FocusRequester, initialKey: String?) {
    var focusedKey by mutableStateOf(initialKey)
        private set

    /** Attach to every focusable item of the list. */
    fun Modifier.trackFocus(key: String, keys: List<String>): Modifier {
        val target = focusedKey?.takeIf { it in keys } ?: keys.firstOrNull()
        val withRequester = if (key == target) focusRequester(requester) else this
        // hasFocus: some items (tv-material Card) focus a child of the modifier's node.
        return withRequester.onFocusChanged { if (it.hasFocus) focusedKey = key }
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
    InitialFocus(focus.requester, ready)
    return focus
}

/**
 * Moves focus to [requester] once [ready] and the window has focus, and again
 * whenever the window gets focus back (after a dialog, the keyboard or
 * returning to the app). A request made before the window has focus, as on a
 * cold start, is otherwise lost, which leaves nothing focused on a TV.
 */
@Composable
fun InitialFocus(requester: FocusRequester, ready: Boolean = true) {
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(ready, windowFocused) {
        if (!ready || !windowFocused) return@LaunchedEffect
        withFrameNanos { } // let lazy lists lay out their items first
        try {
            requester.requestFocus()
        } catch (_: IllegalStateException) {
            // The target is not attached (e.g. the list is empty).
        }
    }
}
