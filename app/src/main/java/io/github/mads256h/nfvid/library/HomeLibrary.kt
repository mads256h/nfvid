package io.github.mads256h.nfvid.library

import android.os.SystemClock
import android.util.Log
import io.github.mads256h.nfvid.browse.BrowseException
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.browse.NaturalOrder
import io.github.mads256h.nfvid.data.MediaSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl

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
 * movies from series. Logs under tag `nfvid.Library`.
 */
class HomeLibrary(
    private val directories: DirectoryRepository,
    private val library: LibraryRepository,
) {
    /** Whether a listing of any of [sources] is cached, so a first [load] can show it at once. */
    fun hasCached(sources: List<MediaSource>): Boolean = sources.any { directories.cached(it.url) != null }

    /**
     * With [refresh], lists the sources again rather than using cached
     * listings (items already loaded stay cached). [onProgress] gets the
     * number of items loaded and the total.
     */
    suspend fun load(
        sources: List<MediaSource>,
        refresh: Boolean,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): HomeContent {
        val start = SystemClock.elapsedRealtime()
        val failures = ArrayList<Pair<MediaSource, String>>()
        val found = coroutineScope {
            sources.map { source ->
                async {
                    try {
                        librariesIn(source, refresh)
                    } catch (e: BrowseException) {
                        Log.w(TAG, "Home: could not list ${source.url}: ${e.message}")
                        synchronized(failures) { failures += source to e.message }
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        val folders = found.flatten().distinctBy { it.url }
        loadAll(folders, onProgress)
        val content = HomeContent.of(found, { library.cached(it)?.isSeries }, failures)
        Log.i(
            TAG,
            "Home: ${content.movies.size} movies, ${content.series.size} series from ${sources.size} sources " +
                "in ${SystemClock.elapsedRealtime() - start} ms" + if (refresh) " (refresh)" else "",
        )
        return content
    }

    private suspend fun listing(url: HttpUrl, refresh: Boolean): DirectoryListing =
        (if (refresh) null else directories.cached(url)) ?: directories.fetch(url)

    /** Throws [BrowseException] if the source itself cannot be listed. */
    private suspend fun librariesIn(source: MediaSource, refresh: Boolean): List<LibraryFolder> {
        val root = listing(source.url, refresh)
        LibraryFolder.libraryOf(root)?.let { return it }
        if (root.folders.size > MAX_SUBFOLDERS) return emptyList()
        return coroutineScope {
            root.folders.map { folder ->
                async {
                    try {
                        LibraryFolder.libraryOf(listing(folder.url, refresh)).orEmpty()
                    } catch (e: BrowseException) {
                        Log.w(TAG, "Home: could not list ${folder.url}: ${e.message}")
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }
    }

    /** Loads the items not cached yet, a few at a time. */
    private suspend fun loadAll(folders: List<LibraryFolder>, onProgress: (Int, Int) -> Unit) {
        var done = folders.count { library.cached(it) != null }
        onProgress(done, folders.size)
        val permits = Semaphore(PARALLEL_LOADS)
        coroutineScope {
            for (folder in folders.filter { library.cached(it) == null }) {
                launch {
                    permits.withPermit {
                        try {
                            library.load(folder)
                        } catch (_: BrowseException) {
                            // Logged by the repository; shown with the movies.
                        }
                    }
                    // Runs on the caller's (main) dispatcher, so no lock is needed.
                    onProgress(++done, folders.size)
                }
            }
        }
    }

    private companion object {
        const val TAG = "nfvid.Library"

        /** A source with more folders than this is not searched for libraries inside it. */
        const val MAX_SUBFOLDERS = 16
        const val PARALLEL_LOADS = 6
    }
}
