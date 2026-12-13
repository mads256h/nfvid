package io.github.mads256h.nfvid.library

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync

/**
 * Supplies metadata for library folders. [LibraryRepository] asks its sources
 * in order and merges what they return (see [Metadata.fillFrom]), so another
 * source, such as TMDB looked up by [LibraryFolder.tmdbId], can be added after
 * the nfo files.
 */
interface MetadataSource {
    /** Name used in logs. */
    val name: String

    /**
     * Metadata for [folder], whose contents are [listing], or null if this
     * source has none. Throws [IOException] if the source could not be read.
     */
    suspend fun lookup(folder: LibraryFolder, listing: DirectoryListing): Metadata?

    /**
     * Metadata for the episode [video] of [series], whose season folder
     * contents are [listing]. Null if this source has none.
     */
    suspend fun lookupEpisode(series: LibraryFolder, video: DirectoryEntry, listing: DirectoryListing): Metadata? = null
}

/** The .nfo files and artwork that Radarr / Sonarr (Kodi metadata) put in the folder. */
class NfoMetadataSource(private val client: OkHttpClient) : MetadataSource {
    override val name = "nfo"

    override suspend fun lookup(folder: LibraryFolder, listing: DirectoryListing): Metadata? {
        val nfo = Artwork.nfoFile(listing) ?: return null
        val metadata = NfoParser.parse(fetchText(nfo.url)) ?: throw IOException("${nfo.name} is not a Kodi nfo file")
        return metadata.copy(
            poster = Artwork.find(listing, Artwork.POSTER),
            fanart = Artwork.find(listing, Artwork.FANART),
        )
    }

    /** "<video name>.nfo" and "<video name>-thumb.jpg" next to the video. */
    override suspend fun lookupEpisode(
        series: LibraryFolder,
        video: DirectoryEntry,
        listing: DirectoryListing,
    ): Metadata? {
        val base = video.name.substringBeforeLast('.')
        val thumb = Artwork.find(listing, emptyList(), base, listOf("thumb"))
        val nfo = listing.otherFiles.firstOrNull { it.name.equals("$base.nfo", ignoreCase = true) }
            ?: return thumb?.let { Metadata(MediaKind.Episode, thumb = it) }
        val metadata = NfoParser.parse(fetchText(nfo.url)) ?: throw IOException("${nfo.name} is not a Kodi nfo file")
        return metadata.copy(thumb = thumb)
    }

    private suspend fun fetchText(url: HttpUrl): String {
        val request = Request.Builder().url(url).build()
        return client.newCall(request).executeAsync().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
            withContext(Dispatchers.IO) { response.body.string() }
        }
    }
}

/** Finds the nfo and the artwork among a folder's files (Kodi naming). */
object Artwork {
    val POSTER = listOf("poster", "folder", "cover")
    val FANART = listOf("fanart", "backdrop", "background")
    private val IMAGE_EXTENSIONS = listOf("jpg", "jpeg", "png", "webp")

    /**
     * The folder's nfo: tvshow.nfo or movie.nfo, else the one named after a
     * video ("Fight Club (1999).nfo"), else the only one.
     */
    fun nfoFile(listing: DirectoryListing): DirectoryEntry? {
        val nfos = listing.otherFiles.filter { it.name.endsWith(".nfo", ignoreCase = true) }
        val videoNames = listing.videos.map { it.name.substringBeforeLast('.') }.toSet()
        return nfos.firstOrNull { it.name.equals("tvshow.nfo", true) || it.name.equals("movie.nfo", true) }
            ?: nfos.firstOrNull { it.name.substringBeforeLast('.') in videoNames }
            ?: nfos.singleOrNull()
    }

    /** "poster.jpg", or "<video name>-poster.jpg", for the first of [names] that exists. */
    fun find(listing: DirectoryListing, names: List<String>): HttpUrl? {
        val videoNames = listing.videos.map { it.name.substringBeforeLast('.') }
        return videoNames.fold(find(listing, names, null, emptyList())) { found, video ->
            found ?: find(listing, emptyList(), video, names)
        }
    }

    /** The first existing "<name>.<ext>" of [names], else "<prefix>-<name>.<ext>" of [prefixed]. */
    fun find(listing: DirectoryListing, names: List<String>, prefix: String?, prefixed: List<String>): HttpUrl? {
        val files = listing.otherFiles.associateBy { it.name.lowercase() }
        val candidates = names + prefixed.mapNotNull { name -> prefix?.let { "$it-$name" } }
        for (name in candidates) {
            for (ext in IMAGE_EXTENSIONS) files["${name.lowercase()}.$ext"]?.let { return it.url }
        }
        return null
    }
}
