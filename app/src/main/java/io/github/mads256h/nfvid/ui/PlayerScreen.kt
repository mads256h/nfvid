package io.github.mads256h.nfvid.ui

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.state.rememberErrorState
import androidx.media3.ui.compose.state.rememberProgressStateWithTickInterval
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.data.PlayerSettings
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.player.DolbyVisionBrightness
import io.github.mads256h.nfvid.player.DolbyVisionProfile7
import io.github.mads256h.nfvid.player.PlaybackDiagnostics
import io.github.mads256h.nfvid.player.SurroundEncoding
import io.github.mads256h.nfvid.player.TransferMonitor
import io.github.mads256h.nfvid.player.createPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

private const val CONTROLS_TIMEOUT_MS = 4_000L
private const val PROGRESS_SAVE_MS = 10_000L
private const val BRIGHTNESS_RESTART_MS = 800L
private const val TAG = "nfvid.Player"

/**
 * Full-screen playback of one video.
 *
 * Remote: OK / play-pause toggles playback, left / rewind seeks back 10 s,
 * right / fast-forward seeks forward 30 s, up opens the audio / subtitle
 * track panel, down / info / menu toggles the stats panel (where OK toggles
 * tunneled playback), Back closes the player. The player closes by itself at
 * the end. Playback resumes from the saved position unless [fromStart]; the
 * position and watched mark are saved to [history].
 */
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    url: HttpUrl,
    title: String,
    httpClient: OkHttpClient,
    settings: PlayerSettings,
    history: WatchHistory,
    fromStart: Boolean,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val transfers = remember { TransferMonitor() }
    val brightness = remember { DolbyVisionBrightness() }
    val surround = remember { SurroundEncoding() }
    val profile7 = remember { DolbyVisionProfile7() }
    val player = remember { createPlayer(context.applicationContext, httpClient, brightness, transfers, surround, profile7) }
    val diagnostics = remember(player) {
        PlaybackDiagnostics(player, view.display, transfers, surround).also(player::addAnalyticsListener)
    }

    // The settings choose the tracks and tunneling. Start only once they are
    // known, so playback does not start with the wrong tracks or mode.
    // Tunneling can change during playback (from the stats panel): the player
    // then re-creates its renderers. Choices made in the track panel are
    // overrides, which these parameters keep.
    val scope = rememberCoroutineScope()
    val prefs by settings.preferences.collectAsState(initial = null)
    LaunchedEffect(prefs, diagnostics.tunnelingFroze) {
        val current = prefs ?: return@LaunchedEffect
        // Off for this video if tunneled playback froze (see PlaybackDiagnostics).
        val tunneling = diagnostics.updateTunneling(current.tunneling)
        surround.mode = current.dtsOutput
        profile7.enabled = current.profile7As81
        player.trackSelectionParameters = (player.trackSelectionParameters as DefaultTrackSelector.Parameters)
            .buildUpon()
            .setTunnelingEnabled(tunneling)
            .setPreferredAudioLanguages(*current.audioLanguages.toTypedArray())
            .setPreferredTextLanguages(*current.subtitleLanguages.toTypedArray())
            // Subtitles only in a preferred language (or forced ones), even if
            // the file marks another track as default.
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        if (player.mediaItemCount == 0) {
            // Resume where the video was left, unless asked to start over.
            brightness.level = settings.brightness(url)
            val start = if (fromStart) 0L else history.state(url)?.takeIf { it.resumeFraction != null }?.positionMs ?: 0L
            if (start > 0) Log.i(TAG, "Resuming at ${formatTime(start)}")
            player.setMediaItem(MediaItem.fromUri(url.toString()), start)
            player.prepare()
            player.playWhenReady = true
        }
    }
    // HDR10 video needs another decoder to be brightened, or to go back. Wait
    // until the slider rests, as this rebuffers.
    LaunchedEffect(brightness.needsRestart) {
        if (!brightness.needsRestart) return@LaunchedEffect
        delay(BRIGHTNESS_RESTART_MS)
        diagnostics.expectRebuffer("Brightness change")
        player.stop()
        player.prepare()
    }
    LaunchedEffect(brightness.failed) {
        if (brightness.failed) diagnostics.reportBrightnessFailed()
    }
    // Resume position and watched mark: saved while playing, on pause, at the
    // end and on leaving. Only once something played, so a video that fails
    // to start keeps its earlier position.
    var played by remember { mutableStateOf(false) }
    fun saveProgress() {
        val duration = player.duration
        if (played && duration != C.TIME_UNSET) history.recordPlayback(url, player.currentPosition, duration)
    }
    DisposableEffect(player) {
        onDispose {
            saveProgress()
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    LaunchedEffect(diagnostics) {
        while (true) {
            delay(1_000)
            diagnostics.tick()
        }
    }

    val state = rememberPlayerState(player, onEnded = {
        saveProgress()
        onExit()
    })
    LaunchedEffect(state.isPlaying) {
        if (!state.isPlaying) return@LaunchedEffect saveProgress()
        played = true
        while (true) {
            delay(PROGRESS_SAVE_MS)
            saveProgress()
        }
    }
    val error = rememberErrorState(player).error

    // Keep the TV from going to sleep while a video plays.
    DisposableEffect(view, state.isPlaying) {
        view.keepScreenOn = state.isPlaying
        onDispose { view.keepScreenOn = false }
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var statsVisible by remember { mutableStateOf(false) }
    var tracksVisible by remember { mutableStateOf(false) }
    var interactions by remember { mutableIntStateOf(0) }
    LaunchedEffect(controlsVisible, state.isPlaying, interactions) {
        if (controlsVisible && state.isPlaying) {
            delay(CONTROLS_TIMEOUT_MS)
            controlsVisible = false
        }
    }
    fun showControls() {
        controlsVisible = true
        interactions++
    }

    val focus = remember { FocusRequester() }
    // The track panel, and whether the player itself has focus.
    val panelFocus = remember { FocusRequester() }
    var playerFocused by remember { mutableStateOf(false) }
    InitialFocus(focus)
    // The track panel takes focus while open; take it back when it closes.
    var hadTracksOpen by remember { mutableStateOf(false) }
    LaunchedEffect(tracksVisible) {
        if (tracksVisible) {
            hadTracksOpen = true
        } else if (hadTracksOpen) {
            try {
                focus.requestFocus()
            } catch (_: IllegalStateException) {
                // Not attached any more: the screen is closing.
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onFocusChanged { playerFocused = it.isFocused }
            .focusable()
            .onKeyEvent { event ->
                // The track panel handles its own keys (focus moves, Back closes it).
                if (tracksVisible) {
                    // Focus should be in the panel; if it never got there, any key moves it.
                    if (!playerFocused) return@onKeyEvent false
                    if (event.type == KeyEventType.KeyDown) {
                        try {
                            panelFocus.requestFocus()
                        } catch (_: IllegalStateException) {
                            // The panel is not laid out yet.
                        }
                    }
                    return@onKeyEvent event.key != Key.Back
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionDown, Key.Info, Key.Menu -> {
                        statsVisible = !statsVisible
                        return@onKeyEvent true
                    }

                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (statsVisible) {
                        val enabled = prefs?.tunneling ?: return@onKeyEvent true
                        scope.launch { settings.setTunneling(!enabled) }
                        return@onKeyEvent true
                    }
                }
                if (error != null) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause, Key.Spacebar ->
                        Util.handlePlayPauseButtonAction(player)

                    Key.MediaPlay -> player.play()

                    Key.MediaPause -> player.pause()

                    Key.DirectionLeft, Key.MediaRewind -> player.seekBack()

                    Key.DirectionRight, Key.MediaFastForward -> player.seekForward()

                    Key.DirectionUp -> {
                        tracksVisible = true
                        return@onKeyEvent true
                    }

                    else -> return@onKeyEvent false
                }
                showControls()
                true
            },
    ) {
        ContentFrame(
            player = player,
            modifier = Modifier.fillMaxSize(),
            surfaceType = SURFACE_TYPE_SURFACE_VIEW,
            contentScale = ContentScale.Fit,
        )

        Subtitles(player, Modifier.fillMaxSize())

        if (state.isBuffering && error == null) {
            Text(
                "Buffering…",
                modifier = Modifier.align(Alignment.Center).background(Color(0x99000000)).padding(16.dp),
                color = Color.White,
            )
        }

        AnimatedVisibility(
            visible = controlsVisible && error == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Controls(player, title, state, issueCount = diagnostics.issues.size, brightness.available)
        }

        if (error != null) ErrorPanel(error, Modifier.align(Alignment.Center))

        // Overscan-safe insets, as in TvScreen.
        val safe = Modifier.padding(horizontal = 48.dp, vertical = 27.dp)
        if (statsVisible) {
            StatsPanel(diagnostics, brightness, view.display, safe.align(Alignment.TopStart))
        } else {
            IssueToast(diagnostics, safe.align(Alignment.TopEnd))
        }

        if (tracksVisible) {
            TrackPanel(
                player,
                brightness,
                onBrightness = {
                    brightness.level = it
                    scope.launch { settings.setBrightness(url, it) }
                },
                onSelect = { diagnostics.expectRebuffer("Track change") },
                onDismiss = { tracksVisible = false },
                modifier = safe.align(Alignment.TopEnd).focusRequester(panelFocus),
            )
        }
    }
}

private class PlayerUiState {
    var isPlaying by mutableStateOf(false)
    var isBuffering by mutableStateOf(true)
}

@Composable
private fun rememberPlayerState(player: Player, onEnded: () -> Unit): PlayerUiState {
    val state = remember { PlayerUiState() }
    val currentOnEnded by rememberUpdatedState(onEnded)
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                state.isPlaying = isPlaying
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                state.isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) currentOnEnded()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return state
}

@OptIn(UnstableApi::class)
@Composable
private fun Controls(player: Player, title: String, state: PlayerUiState, issueCount: Int, hasBrightness: Boolean) {
    // Only ticks while the controls are shown.
    val progress = rememberProgressStateWithTickInterval(player, tickIntervalMs = 500)
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
            .padding(horizontal = 48.dp, vertical = 27.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ProgressBar(progress.currentPositionMs, progress.bufferedPositionMs, progress.durationMs)
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
                buildString {
                    append(if (state.isPlaying) "Playing" else "Paused")
                    if (issueCount > 0) append(" · $issueCount issue${if (issueCount == 1) "" else "s"}")
                    append(if (hasBrightness) " · ▲ tracks, brightness" else " · ▲ tracks")
                    append(" · ▼ stats")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
            )
            Text(
                "${formatTime(progress.currentPositionMs)} / ${formatTime(progress.durationMs)}",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun ProgressBar(positionMs: Long, bufferedMs: Long, durationMs: Long) {
    fun fraction(ms: Long) = if (durationMs > 0) (ms.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0x40FFFFFF)),
    ) {
        Box(Modifier.width(maxWidth * fraction(bufferedMs)).fillMaxHeight().background(Color(0x80FFFFFF)))
        Box(Modifier.width(maxWidth * fraction(positionMs)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
    }
}

@Composable
private fun ErrorPanel(error: PlaybackException, modifier: Modifier) {
    Column(
        modifier
            .padding(48.dp)
            .background(Color(0xE6000000), RoundedCornerShape(12.dp))
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Playback failed", style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text(error.errorCodeName, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
        generateSequence<Throwable>(error) { it.cause }
            .mapNotNull { it.message }
            .distinct()
            .forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White) }
        Text("Press Back to return", style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
    }
}

internal fun formatTime(ms: Long): String {
    if (ms < 0) return "--:--"
    val totalSeconds = ms / 1000
    val h = totalSeconds / 3600
    val m = totalSeconds / 60 % 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
