package io.github.mads256h.nfvid.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.player.DolbyVisionBrightness
import io.github.mads256h.nfvid.player.MediaDescriptions

/**
 * Audio and subtitle tracks of the current video. Choosing one overrides the
 * language preferences for this video only. HDR videos also get a
 * [brightness] slider on top. Back closes the panel.
 *
 * @param onSelect called before a selection changes, which makes the player
 *   rebuffer.
 */
@OptIn(UnstableApi::class)
@Composable
fun TrackPanel(
    player: Player,
    brightness: DolbyVisionBrightness,
    onBrightness: (Int) -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tracks by rememberTracks(player)
    // Back as a key too: with focus inside the panel, Compose otherwise uses the
    // first Back press to clear focus, and only the second reaches BackHandler.
    BackHandler(onBack = onDismiss)

    val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val subtitles = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val subtitlesOff = subtitles.none { it.isSelected }
    // Focus starts on the playing audio track, or on "Off" for a video without audio.
    val initial = remember { FocusRequester() }
    val initialAudio = audio.indexOfFirst { it.isSelected }
    // Start scrolled to that row: a lazy list has not composed rows below the
    // screen, and a focus request for one of them would be lost (leaving
    // nothing in the panel focused). Rows: "Picture" and the brightness (HDR
    // only), "Audio", the audio tracks, "Subtitles", "Off", the
    // subtitle tracks. The top stays in view when that row fits below it.
    val initialRow = (if (brightness.available) 2 else 0) + if (initialAudio >= 0) {
        1 + audio.take(initialAudio).sumOf { it.length }
    } else {
        2 + audio.sumOf { it.length }
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (initialRow <= 3) 0 else initialRow - 1,
    )
    InitialFocus(initial)

    fun select(group: Tracks.Group, index: Int) {
        onSelect()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(group.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .onPreviewKeyEvent {
                if (it.key != Key.Back) return@onPreviewKeyEvent false
                if (it.type == KeyEventType.KeyUp) onDismiss()
                true
            }
            .width(720.dp)
            .fillMaxHeight()
            .background(PanelBackground, RoundedCornerShape(8.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (brightness.available) {
            item(key = "picture") { Header("Picture") }
            item(key = "brightness") { BrightnessItem(brightness.level, brightness.safeLevel, onBrightness) }
        }
        item(key = "audio") { Header("Audio") }
        audio.forEachIndexed { groupIndex, group ->
            for (i in 0 until group.length) {
                item(key = "audio:$groupIndex:$i") {
                    TrackItem(
                        label = MediaDescriptions.trackLabel(group.getTrackFormat(i), C.TRACK_TYPE_AUDIO),
                        selected = group.isTrackSelected(i),
                        supported = group.isTrackSupported(i),
                        onClick = { select(group, i) },
                        modifier = if (groupIndex == initialAudio && i == 0) Modifier.focusRequester(initial) else Modifier,
                    )
                }
            }
        }
        item(key = "subtitles") { Header("Subtitles") }
        item(key = "off") {
            TrackItem(
                label = "Off",
                selected = subtitlesOff,
                supported = true,
                onClick = {
                    onSelect()
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                },
                modifier = if (initialAudio < 0) Modifier.focusRequester(initial) else Modifier,
            )
        }
        subtitles.forEachIndexed { groupIndex, group ->
            for (i in 0 until group.length) {
                item(key = "text:$groupIndex:$i") {
                    TrackItem(
                        label = MediaDescriptions.trackLabel(group.getTrackFormat(i), C.TRACK_TYPE_TEXT),
                        selected = group.isTrackSelected(i),
                        supported = group.isTrackSupported(i),
                        onClick = { select(group, i) },
                    )
                }
            }
        }
    }
}

private val HighlightWarning = Color(0xFFF57C00)

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
    )
}

@Composable
private fun TrackItem(label: String, selected: Boolean, supported: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        selected = selected,
        enabled = supported,
        onClick = onClick,
        headlineContent = {
            Text(
                if (supported) label else "$label (not supported)",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { Text(if (selected) "✓" else " ") },
        modifier = modifier,
    )
}

/**
 * The brightness slider: left / right change it, OK resets it. The part above
 * [safeLevel], where the scene's highlights start to lose detail, is orange.
 */
@Composable
private fun BrightnessItem(level: Int, safeLevel: Int, onChange: (Int) -> Unit) {
    ListItem(
        selected = false,
        onClick = { onChange(0) },
        headlineContent = { Text("Brightness: ${if (level == 0) "unchanged" else "+$level"}") },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(LocalContentColor.current.copy(alpha = 0.25f), RoundedCornerShape(3.dp)),
                ) {
                    // The orange zone shows faintly until the level reaches it.
                    val max = DolbyVisionBrightness.MAX_LEVEL.toFloat()
                    Row(Modifier.fillMaxSize().clip(RoundedCornerShape(3.dp))) {
                        val parts = listOf(
                            minOf(level, safeLevel) to LocalContentColor.current,
                            safeLevel - level to Color.Transparent,
                            level - safeLevel to HighlightWarning,
                            DolbyVisionBrightness.MAX_LEVEL - maxOf(level, safeLevel) to HighlightWarning.copy(alpha = 0.4f),
                        )
                        for ((width, color) in parts) {
                            if (width > 0) Box(Modifier.weight(width / max).fillMaxHeight().background(color))
                        }
                    }
                }
                if (level > safeLevel) {
                    Text("Highlights in this scene lose some detail", color = HighlightWarning)
                } else {
                    Text("◀ ▶ change · OK resets · kept for this video")
                }
            }
        },
        leadingContent = { Text(" ") },
        modifier = Modifier.onPreviewKeyEvent {
            val step = when (it.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> return@onPreviewKeyEvent false
            }
            val next = (level + step).coerceIn(0, DolbyVisionBrightness.MAX_LEVEL)
            if (it.type == KeyEventType.KeyDown && next != level) onChange(next)
            true
        },
    )
}

@Composable
private fun rememberTracks(player: Player): State<Tracks> {
    val tracks = remember(player) { mutableStateOf(player.currentTracks) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(value: Tracks) {
                tracks.value = value
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return tracks
}

/**
 * The current subtitles, drawn by Media3's [SubtitleView] (text and bitmap
 * cues such as PGS) in the user's system caption style.
 */
@OptIn(UnstableApi::class)
@Composable
fun Subtitles(player: Player, modifier: Modifier = Modifier) {
    var cues by remember(player) { mutableStateOf(player.currentCues.cues) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                cues = cueGroup.cues
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    AndroidView(
        factory = { context ->
            SubtitleView(context).apply {
                setUserDefaultStyle()
                setUserDefaultTextSize()
            }
        },
        update = { it.setCues(cues) },
        modifier = modifier,
    )
}
