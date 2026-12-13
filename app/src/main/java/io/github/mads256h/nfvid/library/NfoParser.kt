package io.github.mads256h.nfvid.library

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * Reads Kodi-style .nfo files, as Radarr, Sonarr, Jellyfin and others write
 * them: `<movie>`, `<tvshow>` and `<episodedetails>`. Artwork is not taken
 * from them (their image links point to the internet); see [Artwork].
 */
object NfoParser {
    /** Null if [xml] is not one of the supported nfo documents. */
    fun parse(xml: String): Metadata? {
        val root = Jsoup.parse(xml, Parser.xmlParser()).children().firstOrNull() ?: return null
        val kind = when (root.tagName()) {
            "movie" -> MediaKind.Movie
            "tvshow" -> MediaKind.Series
            "episodedetails" -> MediaKind.Episode
            else -> return null
        }
        val ids = LinkedHashMap<String, String>()
        for (id in root.children().filter { it.tagName() == "uniqueid" }) {
            val type = id.attr("type").lowercase()
            val value = id.text().trim()
            if (type.isNotEmpty() && value.isNotEmpty()) ids[type] = value
        }
        val set = root.sub("set")
        val video = root.sub("fileinfo")?.sub("streamdetails")?.sub("video")
        return Metadata(
            kind = kind,
            title = root.field("title"),
            originalTitle = root.field("originaltitle"),
            year = root.field("year")?.toIntOrNull() ?: root.field("premiered")?.take(4)?.toIntOrNull(),
            plot = root.field("plot") ?: root.field("outline"),
            tagline = root.field("tagline"),
            rating = rating(root),
            runtimeMinutes = root.field("runtime")?.toIntOrNull()?.takeIf { it > 0 },
            genres = root.fields("genre"),
            directors = root.fields("director"),
            studios = root.fields("studio"),
            certification = root.field("mpaa"),
            premiered = root.field("premiered") ?: root.field("aired"),
            endDate = root.field("enddate"),
            status = root.field("status"),
            durationSeconds = video?.field("durationinseconds")?.toIntOrNull()?.takeIf { it > 0 },
            videoFormat = video?.let(::videoFormat),
            // <set>Name</set> (old) or <set tmdbcolid="8091"><name>Name</name></set>
            collection = set?.let {
                val name = it.sub("name")?.text()?.trim() ?: it.ownText().trim()
                if (name.isEmpty()) null else MovieCollection(name, it.attr("tmdbcolid").ifEmpty { null })
            },
            ids = ids,
            season = root.field("season")?.toIntOrNull(),
            episode = root.field("episode")?.toIntOrNull(),
        )
    }

    /** "4K HDR10", "1080p Dolby Vision", "720p". */
    private fun videoFormat(video: Element): String? {
        val width = video.field("width")?.toIntOrNull() ?: 0
        val height = video.field("height")?.toIntOrNull() ?: 0
        val resolution = when {
            width >= 3800 || height >= 2100 -> "4K"
            height > 0 -> "${height}p"
            else -> null
        }
        val hdr = when (video.field("hdrtype")?.lowercase()?.replace(Regex("[^a-z0-9+]"), "")) {
            null, "", "sdr" -> null
            "hdr10" -> "HDR10"
            "hdr10plus", "hdr10+" -> "HDR10+"
            "hlg" -> "HLG"
            "dolbyvision", "dv", "dovi" -> "Dolby Vision"
            else -> "HDR"
        }
        return listOfNotNull(resolution, hdr).joinToString(" ").ifEmpty { null }
    }

    /** The default rating, else the plain `<rating>` value. */
    private fun rating(root: Element): Double? {
        val ratings = root.sub("ratings")?.children()?.filter { it.tagName() == "rating" }.orEmpty()
        val chosen = ratings.firstOrNull { it.attr("default") == "true" } ?: ratings.firstOrNull()
        val fromRatings = chosen?.let { r ->
            val value = r.sub("value")?.text()?.toDoubleOrNull() ?: return@let null
            val max = r.attr("max").toDoubleOrNull() ?: 10.0
            if (max > 0) value * 10 / max else null
        }
        return (fromRatings ?: root.field("rating")?.toDoubleOrNull())?.takeIf { it > 0 }
    }

    private fun Element.sub(tag: String): Element? = children().firstOrNull { it.tagName() == tag }

    private fun Element.field(tag: String): String? = sub(tag)?.text()?.trim()?.ifEmpty { null }

    private fun Element.fields(tag: String): List<String> =
        children().filter { it.tagName() == tag }.map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
}
