package io.github.mads256h.nfvid.browse

import okhttp3.HttpUrl
import org.jsoup.Jsoup

/**
 * Extracts the entries of an auto-generated directory index (nginx autoindex,
 * Apache mod_autoindex, lighttpd mod_dirlisting, python http.server, ...).
 *
 * Rather than depending on any server's markup, every link is resolved against
 * the directory URL and only direct children are kept: this drops parent links,
 * sort links (`?C=N;O=D`), icons and links to other hosts.
 */
object DirectoryParser {
    /** [directoryUrl] must end with `/`. */
    fun parse(html: String, directoryUrl: HttpUrl): DirectoryListing {
        val baseSegments = directoryUrl.encodedPathSegments
        val parentSegments = baseSegments.dropLast(1)
        val seen = HashSet<HttpUrl>()
        val folders = ArrayList<DirectoryEntry>()
        val videos = ArrayList<DirectoryEntry>()
        val otherFiles = ArrayList<DirectoryEntry>()

        for (link in Jsoup.parse(html).select("a[href]")) {
            val url = directoryUrl.resolve(link.attr("href")) ?: continue
            if (url.scheme != directoryUrl.scheme || url.host != directoryUrl.host ||
                url.port != directoryUrl.port || url.query != null || url.fragment != null
            ) {
                continue
            }
            val segments = url.encodedPathSegments
            val isFolder = when {
                // directory/name
                segments.size == baseSegments.size && segments.last().isNotEmpty() -> false

                // directory/name/
                segments.size == baseSegments.size + 1 && segments.last().isEmpty() &&
                    segments[segments.size - 2].isNotEmpty() -> true

                else -> continue
            }
            if (segments.subList(0, parentSegments.size) != parentSegments) continue
            if (!seen.add(url)) continue

            val name = url.pathSegments[parentSegments.size]
            if (name == "." || name == "..") continue
            when {
                isFolder -> folders += DirectoryEntry(name, url)
                isVideoFileName(name) -> videos += DirectoryEntry(name, url)
                else -> otherFiles += DirectoryEntry(name, url)
            }
        }

        val byName = compareBy(NaturalOrder) { entry: DirectoryEntry -> entry.name }
        return DirectoryListing(
            url = directoryUrl,
            folders = folders.sortedWith(byName),
            videos = videos.sortedWith(byName),
            otherFiles = otherFiles.sortedWith(byName),
        )
    }
}
