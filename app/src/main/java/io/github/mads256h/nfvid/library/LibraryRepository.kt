package io.github.mads256h.nfvid.library

import android.os.SystemClock
import android.util.Log
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.DirectoryRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okhttp3.HttpUrl

/** A library folder with its contents and the metadata found for it. */
data class LibraryItem(
    val folder: LibraryFolder,
    val listing: DirectoryListing,
    /** Null if no source had metadata; the folder name is all there is then. */
    val metadata: Metadata?,
) {
    val title: String get() = metadata?.title ?: folder.title
    val year: Int? get() = metadata?.year ?: folder.year

    /** Opens as a series (seasons / episodes) rather than a playable movie. */
    val isSeries: Boolean
        get() = metadata?.kind == MediaKind.Series || (metadata == null && listing.videos.isEmpty())
}

/**
 * Loads [LibraryItem]s: the folder listing, then the [sources] in order,
 * merging their metadata. Results stay in memory, so scrolling back through a
 * grid does not fetch again. Logs under tag `nfvid.Library`.
 */
class LibraryRepository(
    private val directories: DirectoryRepository,
    private val sources: List<MetadataSource>,
) {
    private val cache = object : LinkedHashMap<HttpUrl, LibraryItem>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HttpUrl, LibraryItem>) = size > CACHE_SIZE
    }

    fun cached(folder: LibraryFolder): LibraryItem? = synchronized(cache) { cache[folder.url] }

    // Loads in progress, so a grid card and the details pane share one fetch.
    private val loading = HashMap<HttpUrl, Deferred<LibraryItem>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Throws [BrowseException] if the folder cannot be listed; a failing metadata source is only logged. */
    suspend fun load(folder: LibraryFolder): LibraryItem {
        cached(folder)?.let { return it }
        val job = synchronized(loading) {
            loading.getOrPut(folder.url) {
                scope.async { fetch(folder) }.also { job ->
                    job.invokeOnCompletion { synchronized(loading) { loading.remove(folder.url) } }
                }
            }
        }
        return job.await()
    }

    private suspend fun fetch(folder: LibraryFolder): LibraryItem {
        val start = SystemClock.elapsedRealtime()
        val listing = directories.cached(folder.url) ?: directories.fetch(folder.url)
        var metadata: Metadata? = null
        for (source in sources) {
            val found = try {
                source.lookup(folder, listing)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.w(TAG, "${source.name} metadata for ${folder.displayTitle} failed: ${e.message}")
                null
            } catch (e: RuntimeException) {
                Log.w(TAG, "${source.name} metadata for ${folder.displayTitle} failed", e)
                null
            } ?: continue
            metadata = metadata?.fillFrom(found) ?: found
        }
        val ms = SystemClock.elapsedRealtime() - start
        if (metadata == null) {
            Log.w(TAG, "No metadata for ${folder.displayTitle} (${folder.url}) in $ms ms")
        } else {
            Log.i(TAG, "Metadata for ${folder.displayTitle} in $ms ms: ${metadata.kind}, " +
                "poster ${if (metadata.poster != null) "yes" else "no"}, fanart ${if (metadata.fanart != null) "yes" else "no"}")
        }
        return LibraryItem(folder, listing, metadata).also { synchronized(cache) { cache[folder.url] = it } }
    }

    private companion object {
        const val TAG = "nfvid.Library"
        const val CACHE_SIZE = 1024
    }
}
