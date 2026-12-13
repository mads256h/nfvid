package io.github.mads256h.nfvid.library

import android.os.SystemClock
import android.util.Log
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.DirectoryRepository
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    private val seasons = object : LinkedHashMap<HttpUrl, SeasonDetails>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HttpUrl, SeasonDetails>) = size > SEASON_CACHE_SIZE
    }

    fun cached(season: Season): SeasonDetails? = synchronized(seasons) { seasons[season.url] }

    /** The video files of [season], if its folder listing is cached. */
    fun cachedVideos(season: Season): List<DirectoryEntry>? = directories.cached(season.url)?.videos

    /** The video files of [season] (just the listing, no metadata). Throws [BrowseException]. */
    suspend fun videos(season: Season): List<DirectoryEntry> = cachedVideos(season) ?: directories.fetch(season.url).videos

    // Loads in progress, so a grid card and the details pane share one fetch.
    private val loading = HashMap<Any, Deferred<Any>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Throws [BrowseException] if the folder cannot be listed; a failing metadata source is only logged. */
    suspend fun load(folder: LibraryFolder): LibraryItem {
        cached(folder)?.let { return it }
        return shared(folder.url) { fetch(folder) }
    }

    /**
     * The episodes of [season] of [series], with their metadata. Throws
     * [BrowseException] if the season folder cannot be listed.
     */
    suspend fun season(series: LibraryFolder, season: Season): SeasonDetails {
        cached(season)?.let { return it }
        // Keyed apart from the series: a season without its own folder has the same URL.
        return shared("season" to season.url) { fetchSeason(series, season) }
    }

    /** Runs [load] once for [key] while it is in progress, sharing the result. */
    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> shared(key: Any, load: suspend () -> T): T {
        val job = synchronized(loading) {
            loading.getOrPut(key) {
                scope.async { load() }.also { job ->
                    job.invokeOnCompletion { synchronized(loading) { loading.remove(key) } }
                }
            }
        }
        return job.await() as T
    }

    private suspend fun fetchSeason(series: LibraryFolder, season: Season): SeasonDetails {
        val start = SystemClock.elapsedRealtime()
        val listing = directories.cached(season.url) ?: directories.fetch(season.url)
        val episodes = coroutineScope {
            listing.videos.map { video ->
                async {
                    var metadata: Metadata? = null
                    for (source in sources) {
                        val found = lookup(source, "${series.displayTitle} ${video.name}") {
                            source.lookupEpisode(series, video, listing)
                        } ?: continue
                        metadata = metadata?.fillFrom(found) ?: found
                    }
                    Episode(video, metadata)
                }
            }.awaitAll()
        }.sortedWith(SeasonDetails.ORDER)
        val ms = SystemClock.elapsedRealtime() - start
        val missing = episodes.count { it.metadata?.title == null }
        val summary = "${series.displayTitle} ${season.name}: ${episodes.size} episodes in $ms ms"
        if (missing > 0) Log.w(TAG, "$summary, $missing without metadata") else Log.i(TAG, summary)
        return SeasonDetails(season, episodes).also { synchronized(seasons) { seasons[season.url] = it } }
    }

    /** [block], with a failing source logged and treated as having nothing. */
    private suspend fun lookup(source: MetadataSource, what: String, block: suspend () -> Metadata?): Metadata? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "${source.name} metadata for $what failed: ${e.message}")
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "${source.name} metadata for $what failed", e)
            null
        }

    private suspend fun fetch(folder: LibraryFolder): LibraryItem {
        val start = SystemClock.elapsedRealtime()
        val listing = directories.cached(folder.url) ?: directories.fetch(folder.url)
        var metadata: Metadata? = null
        for (source in sources) {
            val found = lookup(source, folder.displayTitle) { source.lookup(folder, listing) } ?: continue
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
        const val SEASON_CACHE_SIZE = 32
    }
}
