package io.github.mads256h.nfvid.ui

import io.github.mads256h.nfvid.browse.FileInfo
import io.github.mads256h.nfvid.data.Languages
import io.github.mads256h.nfvid.data.WatchState
import io.github.mads256h.nfvid.library.AudioStream
import io.github.mads256h.nfvid.library.MediaKind
import io.github.mads256h.nfvid.library.Metadata
import io.github.mads256h.nfvid.library.NfoParser
import io.github.mads256h.nfvid.library.Rating
import io.github.mads256h.nfvid.library.StreamDetails
import io.github.mads256h.nfvid.library.VideoStream
import io.github.mads256h.nfvid.library.WatchProgress
import okhttp3.HttpUrl
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** One block of the info page: a title, label / value rows and free text. */
internal data class InfoSection(val title: String, val rows: List<Pair<String, String>> = emptyList(), val text: String? = null)

/** The section, or null with nothing in it; rows without a value are left out. */
internal fun infoSection(title: String, vararg rows: Pair<String, String?>, text: String? = null): InfoSection? =
    infoSection(title, rows.toList(), text)

internal fun infoSection(title: String, rows: List<Pair<String, String?>>, text: String? = null): InfoSection? {
    val kept = rows.mapNotNull { (label, value) -> value?.takeIf { it.isNotBlank() }?.let { label to it } }
    return if (kept.isEmpty() && text.isNullOrBlank()) null else InfoSection(title, kept, text?.takeIf { it.isNotBlank() })
}

/** Everything the metadata of a movie, series or episode says, in sections. */
internal fun metadataSections(m: Metadata?, title: String?): List<InfoSection> {
    if (m == null) return emptyList()
    // Episodes only have the file's duration.
    val runtime = m.runtimeMinutes?.let { formatDuration(it * 60) } ?: m.durationSeconds?.let(::formatDuration)
    return listOfNotNull(
        infoSection(
            "Overview",
            "Original title" to m.originalTitle?.takeIf { it != (m.title ?: title) },
            "Tagline" to m.tagline,
            text = m.plot,
        ),
        infoSection(
            "Details",
            "Year" to m.year?.toString(),
            when (m.kind) {
                MediaKind.Movie -> "Released"
                MediaKind.Series -> "First aired"
                MediaKind.Episode -> "Aired"
            } to formatDate(m.premiered),
            "Ended" to formatDate(m.endDate),
            "Status" to m.status,
            "Runtime" to runtime,
            "Certification" to m.certification,
            "Genres" to m.genres.joinToString().ifEmpty { null },
            (if (m.kind == MediaKind.Movie) "Studios" else "Network") to m.studios.joinToString().ifEmpty { null },
            "Countries" to m.countries.joinToString().ifEmpty { null },
            "Collection" to m.collection?.name,
        ),
        infoSection(
            "Ratings",
            m.ratings.map { ratingSource(it.source) to formatRating(it) }.ifEmpty {
                listOf("Rating" to m.rating?.let { "%.1f / 10".format(Locale.getDefault(), it) })
            },
        ),
        infoSection(
            "Credits",
            "Directed by" to m.directors.joinToString().ifEmpty { null },
            "Written by" to m.writers.joinToString().ifEmpty { null },
        ),
        // Kept even without roles (the name alone is worth showing).
        m.cast.takeIf { it.isNotEmpty() }?.let { cast -> InfoSection("Cast", cast.map { it.name to it.role.orEmpty() }) },
        infoSection("IDs", m.ids.map { (provider, id) -> idProvider(provider) to id }),
    )
}

/** The file (name, size, location, playback state) and its streams. */
internal fun fileSections(
    name: String,
    url: HttpUrl,
    file: FileInfo?,
    streams: StreamDetails?,
    watch: WatchState?,
    title: String = "File",
): List<InfoSection> = listOfNotNull(
    infoSection(
        title,
        "Name" to name,
        "Size" to file?.size?.let(::formatBytes),
        "Modified" to file?.modified?.let {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(it)
        },
        "Location" to displayUrl(url),
        "Playback" to watchStatus(watch),
    ),
    streams?.video?.let(::videoSection),
    streams?.audio?.takeIf { it.isNotEmpty() }?.let { audio ->
        infoSection("Audio", audio.mapIndexed { i, a -> "${i + 1}" to audioLine(a) })
    },
    streams?.subtitles?.takeIf { it.isNotEmpty() }?.let { subs ->
        // "English (4), Arabic (2)", in file order.
        val counts = subs.groupingBy { Languages.name(it) }.eachCount()
        infoSection(
            "Subtitles",
            "Streams" to subs.size.toString(),
            text = counts.entries.joinToString { (lang, n) -> if (n > 1) "$lang ($n)" else lang },
        )
    },
)

/** [url] as people read it: "http://server/movies/Fight Club (1999)/" (path unescaped). */
internal fun displayUrl(url: HttpUrl): String {
    val port = if (url.port == HttpUrl.defaultPort(url.scheme)) "" else ":${url.port}"
    return "${url.scheme}://${url.host}$port/" + url.pathSegments.joinToString("/")
}

/** "Watched", "Resume from 1:02:03 of 2:19:00", "Not watched". */
internal fun watchStatus(watch: WatchState?): String {
    val resume = watch?.takeIf { it.resumeFraction != null }?.let {
        "Resume from ${formatTime(it.positionMs)} of ${formatTime(it.durationMs)}"
    }
    return when {
        watch?.watched == true && resume != null -> "Watched · $resume"
        watch?.watched == true -> "Watched"
        resume != null -> resume
        else -> "Not watched"
    }
}

/** "3 of 10 watched", "All 10 watched", "None of 10 watched". */
internal fun progressStatus(progress: WatchProgress): String = when {
    progress.complete -> "All ${progress.total} watched"
    progress.watched == 0 -> "None of ${progress.total} watched"
    else -> "${progress.watched} of ${progress.total} watched"
}

private fun videoSection(v: VideoStream): InfoSection? {
    val resolution = if (v.width != null && v.height != null) "${v.width} × ${v.height}" else null
    return infoSection(
        "Video",
        "Codec" to v.codec?.let(::codecName),
        "Resolution" to resolution,
        "HDR" to (NfoParser.hdrName(v.hdrType) ?: v.hdrType?.let { "SDR" }),
        "Frame rate" to v.frameRate?.let { "${formatNumber(it)} fps" },
        "Aspect ratio" to v.aspect?.let { "%.2f:1".format(Locale.ROOT, it) },
        "Bitrate" to v.bitrate?.let(::formatBitrate),
        "Scan" to v.scanType,
    )
}

/** "English · DTS-HD MA 5.1 · 1.8 Mbit/s" */
private fun audioLine(a: AudioStream): String = listOfNotNull(
    a.language?.let(Languages::name),
    listOfNotNull(a.codec?.let(::codecName), a.channels?.let(::channelLayout)).joinToString(" ").ifEmpty { null },
    a.bitrate?.let(::formatBitrate),
).joinToString(" · ").ifEmpty { "Unknown" }

private fun formatRating(r: Rating): String {
    val value = if (r.max == 100.0) "${formatNumber(r.value)} %" else "${formatNumber(r.value)} / ${formatNumber(r.max)}"
    return listOfNotNull(value, r.votes?.let { "%,d votes".format(Locale.getDefault(), it) }).joinToString(" · ")
}

private fun ratingSource(source: String): String = when (source.lowercase()) {
    "imdb" -> "IMDb"
    "themoviedb", "tmdb" -> "TMDB"
    "tvdb" -> "TheTVDB"
    "trakt" -> "Trakt"
    "metacritic" -> "Metacritic"
    "tomatometerallcritics" -> "Rotten Tomatoes"
    "tomatometerallaudience" -> "Rotten Tomatoes (audience)"
    else -> source.replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

private fun idProvider(provider: String): String = when (provider) {
    "imdb" -> "IMDb"
    "tmdb" -> "TMDB"
    "tvdb" -> "TheTVDB"
    "tvmaze" -> "TVmaze"
    "sonarr" -> "Sonarr"
    "radarr" -> "Radarr"
    else -> provider.replaceFirstChar { it.titlecase(Locale.getDefault()) }
}

/** Display names for the codec names nfo files use ("hevc", "ac3", "DTS-HD MA"). */
internal fun codecName(codec: String): String = when (codec.lowercase()) {
    "hevc", "h265", "x265" -> "HEVC"
    "h264", "avc", "x264" -> "H.264"
    "av1" -> "AV1"
    "vp9" -> "VP9"
    "vc1", "vc-1" -> "VC-1"
    "mpeg2video", "mpeg2" -> "MPEG-2"
    "ac3" -> "AC-3"
    "eac3" -> "E-AC-3"
    "truehd" -> "TrueHD"
    "dts" -> "DTS"
    "aac" -> "AAC"
    "flac" -> "FLAC"
    "opus" -> "Opus"
    "mp3" -> "MP3"
    else -> codec
}

/** 2 → "stereo", 6 → "5.1", 8 → "7.1". */
internal fun channelLayout(channels: Int): String = when (channels) {
    1 -> "mono"
    2 -> "stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "$channels ch"
}

/** "79.9 GB" (decimal units, as file managers show them). */
internal fun formatBytes(bytes: Long): String {
    val units = listOf("B", "kB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1000
        unit++
    }
    return if (unit == 0) "$bytes B" else "%.1f %s".format(Locale.getDefault(), value, units[unit])
}

/** "66.1 Mbit/s", "448 kbit/s". */
internal fun formatBitrate(bitsPerSecond: Long): String = when {
    bitsPerSecond >= 1_000_000 -> "%.1f Mbit/s".format(Locale.getDefault(), bitsPerSecond / 1_000_000.0)
    else -> "${bitsPerSecond / 1000} kbit/s"
}

/** 24.0 → "24", 23.976 → "23.976". */
private fun formatNumber(value: Double): String =
    if (value == Math.floor(value)) value.toLong().toString() else "%.3f".format(Locale.getDefault(), value).trimEnd('0')
