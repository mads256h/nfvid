@file:UseSerializers(HttpUrlSerializer::class)

package io.github.mads256h.nfvid.browse

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import okhttp3.HttpUrl

@Serializable
data class DirectoryEntry(val name: String, val url: HttpUrl)

/** Size and last change of a file on the server (from a HEAD request). */
data class FileInfo(val size: Long?, val modified: Instant?)

/** The contents of one HTTP directory. Folders and videos are in natural order. */
@Serializable
data class DirectoryListing(
    val url: HttpUrl,
    val folders: List<DirectoryEntry>,
    val videos: List<DirectoryEntry>,
    /** Files that are not videos (subtitles, .nfo, images, ...), in natural order; not shown. */
    val otherFiles: List<DirectoryEntry>,
) {
    val otherFileCount: Int get() = otherFiles.size
}

/** The folders of this listing that are not in [now], a newer listing of the same directory. */
fun DirectoryListing.removedFolders(now: DirectoryListing): List<HttpUrl> {
    val still = now.folders.mapTo(HashSet()) { it.url }
    return folders.map { it.url }.filter { it !in still }
}

/** Whether this URL is [folder] or lies inside it. */
fun HttpUrl.isWithin(folder: HttpUrl): Boolean {
    val inside = folder.toString().let { if (it.endsWith('/')) it else "$it/" }
    return this == folder || toString().startsWith(inside)
}

private val VIDEO_EXTENSIONS = setOf(
    "3gp", "avi", "flv", "m2ts", "m4v", "mkv", "mov", "mp4", "mpeg", "mpg", "mts", "ogv", "ts",
    "vob", "webm", "wmv",
)

fun isVideoFileName(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS

/**
 * Compares strings case-insensitively, with runs of digits compared as numbers,
 * so "Episode 2" sorts before "Episode 10".
 */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isAsciiDigit() && b[j].isAsciiDigit()) {
                val startA = i
                val startB = j
                while (i < a.length && a[i].isAsciiDigit()) i++
                while (j < b.length && b[j].isAsciiDigit()) j++
                val numA = a.substring(startA, i).trimStart('0')
                val numB = b.substring(startB, j).trimStart('0')
                if (numA.length != numB.length) return numA.length - numB.length
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else {
                val cmp = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        val rest = (a.length - i).compareTo(b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'
}
