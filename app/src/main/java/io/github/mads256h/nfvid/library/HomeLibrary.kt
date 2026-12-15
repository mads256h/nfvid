package io.github.mads256h.nfvid.library

import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.browse.NaturalOrder
import io.github.mads256h.nfvid.data.MediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The movies and series of all sources, for the home screen. */
data class HomeContent(
    val movies: List<LibraryFolder>,
    val series: List<LibraryFolder>,
    /** Sources that could not be listed, with the error. */
    val failures: List<Pair<MediaSource, String>> = emptyList(),
) {
    companion object {
        /**
         * The library folders [found] in the sources, each kept once (a folder
         * can be reachable from two sources), split by [isSeries] and sorted by
         * title. A folder of unknown kind (null: it could not be listed) goes
         * with the movies, where opening it shows its files.
         */
        fun of(
            found: List<List<LibraryFolder>>,
            isSeries: (LibraryFolder) -> Boolean?,
            failures: List<Pair<MediaSource, String>> = emptyList(),
        ): HomeContent {
            val folders = found.flatten().distinctBy { it.url }
                .sortedWith(compareBy(NaturalOrder, LibraryFolder::title).thenBy { it.year ?: 0 })
            val (series, movies) = folders.partition { isSeries(it) == true }
            return HomeContent(movies, series, failures)
        }
    }
}

/**
 * Finds the library folders (see [LibraryFolder.libraryOf]) of all sources: a
 * source that is a library itself, or the libraries directly inside it (for a
 * source with up to [MAX_SUBFOLDERS] folders), and loads every item to tell
 * movies from series. [sync] shows what is cached at once and updates it
 * from the server in the background. Logs under tag `nfvid.Library`.
 */
class HomeLibrary(
    private val directories: DirectoryRepository,
    private val library: LibraryRepository,
    private val status: SyncStatus,
    /** Completes when the saved cache is loaded. */
    private val restored: Deferred<Unit>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableContent = MutableStateFlow<HomeContent?>(null)

    /** Null until something is known: the cache was empty and the first update has not finished. */
    val content: StateFlow<HomeContent?> = mutableContent

    private var synced: List<MediaSource>? = null
    private var syncStarted = 0L
    private var syncJob: Job? = null

    /**
     * Shows the cached libraries of [sources] at once, then lists the
     * sources again and fetches every item from the server, updating
     * [content] (and each item) as it goes. Does nothing while an update of
     * the same sources runs or if one started less than [RESYNC_MS] ago.
     * Call on the main thread.
     */
    fun sync(sources: List<MediaSource>) {
        val now = SystemClock.elapsedRealtime()
        if (sources == synced && (syncJob?.isActive == true || now - syncStarted < RESYNC_MS)) return
        syncJob?.cancel()
        synced = sources
        syncStarted = now
        syncJob = scope.launch {
            restored.await()
            fromCache(sources)?.let {
                mutableContent.value = it
                Log.i(
                    TAG,
                    "Home: ${it.movies.size} movies, ${it.series.size} series from the cache, " +
                        "${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} ms after the app started",
                )
            }
            update(sources)
        }
    }

    /** The content of [sources] from the cached listings and items only, or null if none is cached. */
    private fun fromCache(sources: List<MediaSource>): HomeContent? {
        val found = sources.mapNotNull { source ->
            val root = directories.cached(source.url) ?: return@mapNotNull null
            LibraryFolder.libraryOf(root) ?: if (root.folders.size > MAX_SUBFOLDERS) {
                emptyList()
            } else {
                root.folders.flatMap { folder -> directories.cached(folder.url)?.let(LibraryFolder::libraryOf).orEmpty() }
            }
        }
        if (found.isEmpty()) return null
        return HomeContent.of(found, { library.cached(it)?.isSeries })
    }

    private suspend fun update(sources: List<MediaSource>) {
        val start = SystemClock.elapsedRealtime()
        // Counted, so the progress shows while the sources are listed.
        status.add(sources.size)
        var sourcesDone = false
        try {
            listAndRefresh(sources, start) { sourcesDone = true }
        } finally {
            // Cancelled (the sources changed): the progress must not stay unfinished.
            if (!sourcesDone) repeat(sources.size) { status.done() }
        }
    }

    private suspend fun listAndRefresh(sources: List<MediaSource>, start: Long, onSourcesDone: () -> Unit) {
        val failures = ArrayList<Pair<MediaSource, String>>()
        val found = coroutineScope {
            sources.map { source ->
                async {
                    try {
                        librariesIn(source)
                    } catch (e: BrowseException) {
                        Log.w(TAG, "Home: could not list ${source.url}: ${e.message}")
                        failures += source to e.message
                        // The cached libraries stay until the source can be listed again.
                        fromCache(listOf(source))?.let { it.movies + it.series }.orEmpty()
                    }
                }
            }.awaitAll()
        }
        val folders = found.flatten().distinctBy { it.url }
        if (mutableContent.value != null) mutableContent.value = HomeContent.of(found, { library.cached(it)?.isSeries }, failures)
        coroutineScope {
            // Counted before the sources are done, so both are one update.
            launch(start = CoroutineStart.UNDISPATCHED) { library.refreshAll(folders, again = true) }
            for (source in sources) {
                status.done(failures.firstOrNull { it.first == source }?.let { "${source.displayName}: ${it.second}" })
            }
            onSourcesDone()
        }
        val content = HomeContent.of(found, { library.cached(it)?.isSeries }, failures)
        mutableContent.value = content
        Log.i(
            TAG,
            "Home: ${content.movies.size} movies, ${content.series.size} series from ${sources.size} sources " +
                "updated in ${SystemClock.elapsedRealtime() - start} ms",
        )
    }

    /** Throws [BrowseException] if the source itself cannot be listed. */
    private suspend fun librariesIn(source: MediaSource): List<LibraryFolder> {
        val root = directories.fetch(source.url)
        LibraryFolder.libraryOf(root)?.let { return it }
        if (root.folders.size > MAX_SUBFOLDERS) return emptyList()
        return coroutineScope {
            root.folders.map { folder ->
                async {
                    try {
                        LibraryFolder.libraryOf(directories.fetch(folder.url)).orEmpty()
                    } catch (e: BrowseException) {
                        Log.w(TAG, "Home: could not list ${folder.url}: ${e.message}")
                        directories.cached(folder.url)?.let(LibraryFolder::libraryOf).orEmpty()
                    }
                }
            }.awaitAll().flatten()
        }
    }

    private companion object {
        const val TAG = "nfvid.Library"

        /** A source with more folders than this is not searched for libraries inside it. */
        const val MAX_SUBFOLDERS = 16

        /** Coming back to the app updates the library again after this long. */
        const val RESYNC_MS = 10 * 60_000L
    }
}
