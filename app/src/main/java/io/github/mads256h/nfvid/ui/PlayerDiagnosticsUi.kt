package io.github.mads256h.nfvid.ui

import android.os.SystemClock
import android.view.Display
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.player.DolbyVisionBrightness
import io.github.mads256h.nfvid.player.MediaDescriptions
import io.github.mads256h.nfvid.player.PlaybackDiagnostics
import io.github.mads256h.nfvid.player.PlaybackIssue
import io.github.mads256h.nfvid.player.PlaybackSample
import io.github.mads256h.nfvid.player.Severity
import kotlinx.coroutines.delay

private const val ISSUE_TOAST_MS = 6_000L
internal val PanelBackground = Color(0xD9000000)
private val WarningColor = Color(0xFFFFB74D)
private val ErrorColor = Color(0xFFFF6E6E)

private fun Severity.color() = if (this == Severity.Error) ErrorColor else WarningColor

/**
 * Briefly shows each new (or updated) issue. Errors stay on screen, since
 * they usually explain what the picture or sound is missing.
 */
@Composable
fun IssueToast(diagnostics: PlaybackDiagnostics, modifier: Modifier = Modifier) {
    val latest = diagnostics.issues.lastOrNull()
    val lastError = diagnostics.issues.lastOrNull { it.severity == Severity.Error }
    var showLatest by remember { mutableStateOf(false) }
    LaunchedEffect(latest) {
        if (latest == null) return@LaunchedEffect
        showLatest = true
        delay(ISSUE_TOAST_MS)
        showLatest = false
    }
    val issue = if (showLatest) latest else lastError
    AnimatedVisibility(visible = issue != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        val shown = issue ?: return@AnimatedVisibility
        Row(
            Modifier
                .widthIn(max = 640.dp)
                .background(PanelBackground, RoundedCornerShape(8.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column {
                Text(shown.title, color = shown.severity.color(), fontWeight = FontWeight.Bold)
                Text(
                    shown.detail,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Press ▼ for details",
                    color = Color.LightGray,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** Everything known about the current playback, plus recent issues. Updates twice a second. */
@Composable
fun StatsPanel(
    diagnostics: PlaybackDiagnostics,
    brightness: DolbyVisionBrightness,
    display: Display?,
    modifier: Modifier = Modifier,
) {
    var sample by remember { mutableStateOf(diagnostics.sample()) }
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(diagnostics) {
        while (true) {
            sample = diagnostics.sample()
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }

    Column(
        modifier
            .widthIn(max = 900.dp)
            .background(PanelBackground, RoundedCornerShape(8.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        statsLines(diagnostics, sample, display).forEach { (label, value) ->
            StatLine(label, brightness.convertingDecoder?.takeIf { label == "Video decoder" } ?: value)
        }
        if (brightness.available) {
            val note = if (brightness.convertingDecoder != null) ", HDR10 played as Dolby Vision" else ""
            StatLine("Brightness", if (brightness.level == 0) "unchanged" else "+${brightness.level}$note")
        }
        val issues = diagnostics.issues
        Text(
            if (issues.isEmpty()) "No issues" else "Issues (${issues.size}, newest first)",
            color = Color.White,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 8.dp),
        )
        issues.asReversed().take(8).forEach { IssueLine(it, now) }
    }
}

private fun statsLines(d: PlaybackDiagnostics, s: PlaybackSample, display: Display?): List<Pair<String, String>> {
    val mode = display?.mode
    val frames = if (s.renderedFrames + s.droppedFrames > 0) {
        if (d.tunnelingActive) {
            "${s.renderedFrames} rendered (dropped frames are not visible while tunneled)"
        } else {
            "${s.droppedFrames} dropped / ${s.renderedFrames} rendered (max ${s.maxConsecutiveDropped} in a row)"
        }
    } else {
        "–"
    }
    val network = buildString {
        append(if (s.throughput > 0) MediaDescriptions.mbps(s.throughput) else "–")
        d.averageBitrate?.let { append(", video averages ").append(MediaDescriptions.mbps(it)) }
    }
    return listOf(
        "Video" to (d.videoFormat?.let(MediaDescriptions::video) ?: "–"),
        "Video decoder" to (d.videoDecoder ?: "–"),
        "Frame rate" to frameRate(d, s),
        "Audio" to (d.audioFormat?.let(MediaDescriptions::audio) ?: "–"),
        "Subtitles" to (d.subtitleTrack ?: "off"),
        "Audio output" to (
            d.audioOutput?.let {
                val how = when {
                    it.reencoded -> "encoded from audio decoded by ${d.audioDecoder ?: "?"}"
                    it.passthrough -> "passthrough"
                    else -> "decoded by ${d.audioDecoder ?: "?"}"
                }
                "${MediaDescriptions.encoding(it.encoding)} $how, ${it.channels} ch ${it.sampleRate / 1000} kHz"
            } ?: "–"
            ),
        "Display" to (
            mode?.let {
                val hdr = PlaybackDiagnostics.hdrTypeNames(it.supportedHdrTypes).ifEmpty { "no HDR" }
                "${it.physicalWidth}x${it.physicalHeight} @ ${MediaDescriptions.fps(it.refreshRate)} Hz ($hdr)"
            } ?: "–"
            ),
        "Tunneling" to when {
            !d.tunnelingRequested -> "off (OK to turn on)"
            d.tunnelingActive -> "on (OK to turn off)"
            d.tunnelingFroze -> "on, but off for this video: the picture froze (OK to turn off)"
            else -> "on, but not available for this video (OK to turn off)"
        },
        "Frames" to frames,
        "Buffer" to "%.1f s".format(s.bufferedMs / 1000.0),
        "Download" to network,
        "First frame" to (d.timeToFirstFrameMs?.let { "$it ms after opening" } ?: "–"),
    )
}

@Composable
private fun StatLine(label: String, value: String) {
    Row {
        Text(
            label,
            color = Color.LightGray,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            modifier = Modifier.width(150.dp),
        )
        Text(value, color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
    }
}

@Composable
private fun IssueLine(issue: PlaybackIssue, now: Long) {
    val ago = (now - issue.atMs) / 1000
    Text(
        "${formatTime(issue.positionMs)}  ${issue.title}: ${issue.detail}  (${ago}s ago)",
        color = issue.severity.color(),
        fontFamily = FontFamily.Monospace,
        fontSize = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The declared frame rate if the container has one, otherwise the measured one. */
private fun frameRate(d: PlaybackDiagnostics, s: PlaybackSample): String {
    val declared = d.videoFormat?.frameRate?.takeIf { it > 0 }
    return when {
        declared != null -> "${MediaDescriptions.fps(declared)} fps (declared)"
        s.measuredFrameRate > 0 -> "${MediaDescriptions.fps(s.measuredFrameRate)} fps (measured)"
        else -> "–"
    }
}
