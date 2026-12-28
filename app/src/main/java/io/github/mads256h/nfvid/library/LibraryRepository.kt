package io.github.mads256h.nfvid.library

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.browse.isWithin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import java.io.IOException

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
 * merging their metadata. Results are kept (and saved across restarts by
 * [LibraryStore]), so they show at once; [refresh] fetches them again from
 * the server. Each item and season is a Compose state: a screen that reads
 * [cached] is updated when a refresh changes what it shows. Changes are
 * made on the main thread. Logs under tag `nfvid.Library`.
 */
class LibraryRepository(
    private val directories: DirectoryRepository,
    private val sources: List<MetadataSource>,
    private val status: SyncStatus,
) {
    private val items = HashMap<HttpUrl, MutableState<LibraryItem?>>()
    private val seasons = HashMap<HttpUrl, MutableState<SeasonDetails?>>()

    /** Items and seasons fetched from the server since the app started. */
    private val fresh = HashSet<HttpUrl>()
    private val freshSeasons = HashSet<HttpUrl>()

    private val changeCount = MutableStateFlow(0L)

    /** Counts the changes, so they can be saved. */
    val changes: StateFlow<Long> = changeCount

    init {
        directories.onRemoved(::forget)
    }

    /** Drops the items and seasons in [folders], which are gone from the server. */
    private fun forget(folders: List<HttpUrl>) {
        fun gone(url: HttpUrl) = folders.any { url.isWithin(it) }
        val goneItems = synchronized(items) { items.filterKeys(::gone).values.filter { it.value != null } }
        val goneSeasons = synchronized(seasons) { seasons.filterKeys(::gone).values.filter { it.value != null } }
        if (goneItems.isEmpty() && goneSeasons.isEmpty()) return
        goneItems.forEach { it.value = null }
        goneSeasons.forEach { it.value = null }
        fresh.removeAll(::gone)
        freshSeasons.removeAll(::gone)
        Log.i(TAG, "Removed ${goneItems.size} items and ${goneSeasons.size} seasons that are gone from the server")
        changeCount.update { it + 1 }
    }

    private fun itemState(url: HttpUrl) = synchronized(items) { items.getOrPut(url) { mutableStateOf(null) } }
    private fun seasonState(url: HttpUrl) = synchronized(seasons) { seasons.getOrPut(url) { mutableStateOf(null) } }

    fun cached(folder: LibraryFolder): LibraryItem? = itemState(folder.url).value

    fun cached(season: Season): SeasonDetails? = seasonState(season.url).value

    /** Every item and season details, for saving. */
    fun allItems(): List<LibraryItem> = synchronized(items) { items.values.mapNotNull { it.value } }
    fun allSeasons(): List<SeasonDetails> = synchronized(seasons) { seasons.values.mapNotNull { it.value } }

    /** Puts saved items and seasons back (on the main thread), keeping any loaded meanwhile. */
    fun restore(restoredItems: List<LibraryItem>, restoredSeasons: List<SeasonDetails>) {
        for (item in restoredItems) itemState(item.folder.url).let { if (it.value == null) it.value = item }
        for (details in restoredSeasons) seasonState(details.season.url).let { if (it.value == null) it.value = details }
    }

    private fun store(item: LibraryItem) {
        itemState(item.folder.url).value = item
        changeCount.update { it + 1 }
    }

    private fun store(details: SeasonDetails) {
        seasonState(details.season.url).value = details
        changeCount.update { it + 1 }
    }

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
        return shared(folder.url) { fetch(folder, refresh = false) }
    }

    /**
     * Fetches [folder] again from the server (listing and metadata). Throws
     * [BrowseException] if it cannot be listed; the cached item stays then.
     */
    suspend fun refresh(folder: LibraryFolder): LibraryItem = shared("refresh" to folder.url) { fetch(folder, refresh = true) }

    /**
     * Loads [folders] from the server, a few at a time, the ones not cached
     * first; with [again] false, skipping those fetched since the app
     * started. The progress goes to [SyncStatus].
     */
    suspend fun refreshAll(folders: List<LibraryFolder>, again: Boolean) {
        val todo = folders.filter { again || it.url !in fresh }.sortedBy { cached(it) != null }
        if (todo.isEmpty()) return
        status.add(todo.size)
        val permits = Semaphore(PARALLEL_LOADS)
        coroutineScope {
            for (folder in todo) {
                launch {
                    var error: String? = null
                    try {
                        permits.withPermit { refresh(folder) }
                    } catch (e: BrowseException) {
                        error = "${folder.displayTitle}: ${e.message}"
                    } finally {
                        // Also when cancelled, so the progress does not stay unfinished.
                        status.done(error)
                    }
                }
            }
        }
    }

    /** Loads the [folders] not cached yet, a few at a time. */
    suspend fun loadAll(folders: List<LibraryFolder>) {
        val permits = Semaphore(PARALLEL_LOADS)
        coroutineScope {
            for (folder in folders.filter { cached(it) == null }) {
                launch {
                    permits.withPermit {
                        try {
                            load(folder)
                        } catch (_: BrowseException) {
                            // Logged by the repository; shown as a single item.
                        }
                    }
                }
            }
        }
    }

    /**
     * The episodes of [season] of [series], with their metadata. Throws
     * [BrowseException] if the season folder cannot be listed.
     */
    suspend fun season(series: LibraryFolder, season: Season): SeasonDetails {
        cached(season)?.let { return it }
        // Keyed apart from the series: a season without its own folder has the same URL.
        return shared("season" to season.url) { fetchSeason(series, season, refresh = false) }
    }

    /**
     * Fetches [season] again from the server, unless it was since the app
     * started, keeping the cached one if that fails. Progress goes to [SyncStatus].
     */
    suspend fun refreshSeason(series: LibraryFolder, season: Season) {
        if (season.url in freshSeasons) return
        status.add(1)
        var error: String? = null
        try {
            shared("season refresh" to season.url) { fetchSeason(series, season, refresh = true) }
        } catch (e: BrowseException) {
            error = "${series.displayTitle} ${season.name}: ${e.message}"
        } finally {
            status.done(error)
        }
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

    private suspend fun fetchSeason(series: LibraryFolder, season: Season, refresh: Boolean): SeasonDetails {
        val start = SystemClock.elapsedRealtime()
        val cachedListing = if (refresh) null else directories.cached(season.url)
        val listing = cachedListing ?: directories.fetch(season.url)
        val previous = cached(season)?.episodes?.associateBy { it.video.url }
        val episodes = coroutineScope {
            listing.videos.map { video ->
                async {
                    val found = lookupAll("${series.displayTitle} ${video.name}") {
                        it.lookupEpisode(series, video, listing)
                    }
                    // A source that failed this time keeps what it found before.
                    Episode(video, if (found.failed) previous?.get(video.url)?.metadata ?: found.metadata else found.metadata)
                }
            }.awaitAll()
        }.sortedWith(SeasonDetails.ORDER)
        val ms = SystemClock.elapsedRealtime() - start
        val missing = episodes.count { it.metadata?.title == null }
        val summary = "${series.displayTitle} ${season.name}: ${episodes.size} episodes in $ms ms" +
            if (refresh) " (refresh)" else ""
        if (missing > 0) Log.w(TAG, "$summary, $missing without metadata") else Log.i(TAG, summary)
        if (cachedListing == null) freshSeasons += season.url
        return SeasonDetails(season, episodes).also(::store)
    }

    private class Found(val metadata: Metadata?, val failed: Boolean)

    /** The merged metadata of all sources; [Found.failed] if one could not be read (logged). */
    private suspend fun lookupAll(what: String, block: suspend (MetadataSource) -> Metadata?): Found {
        var metadata: Metadata? = null
        var failed = false
        for (source in sources) {
            val found = try {
                block(source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.w(TAG, "${source.name} metadata for $what failed: ${e.message}")
                failed = true
                null
            } catch (e: RuntimeException) {
                Log.w(TAG, "${source.name} metadata for $what failed", e)
                failed = true
                null
            } ?: continue
            metadata = metadata?.fillFrom(found) ?: found
        }
        return Found(metadata, failed)
    }

    private suspend fun fetch(folder: LibraryFolder, refresh: Boolean): LibraryItem {
        val start = SystemClock.elapsedRealtime()
        val cachedListing = if (refresh) null else directories.cached(folder.url)
        val listing = cachedListing ?: directories.fetch(folder.url)
        val found = lookupAll(folder.displayTitle) { it.lookup(folder, listing) }
        // A source that failed this time keeps what it found before.
        val metadata = if (found.failed) cached(folder)?.metadata ?: found.metadata else found.metadata
        val ms = SystemClock.elapsedRealtime() - start
        val how = if (refresh) " (refresh)" else ""
        if (metadata == null) {
            Log.w(TAG, "No metadata for ${folder.displayTitle} (${folder.url}) in $ms ms$how")
        } else {
            Log.i(
                TAG,
                "Metadata for ${folder.displayTitle} in $ms ms$how: ${metadata.kind}, " +
                    "poster ${if (metadata.poster != null) "yes" else "no"}, fanart ${if (metadata.fanart != null) "yes" else "no"}",
            )
        }
        if (cachedListing == null) fresh += folder.url
        return LibraryItem(folder, listing, metadata).also(::store)
    }

    private companion object {
        const val TAG = "nfvid.Library"
        const val PARALLEL_LOADS = 6
    }
}
