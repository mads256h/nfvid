@file:UseSerializers(HttpUrlSerializer::class)
@file:OptIn(ExperimentalSerializationApi::class, FlowPreview::class)

package io.github.mads256h.nfvid.library

import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import io.github.mads256h.nfvid.browse.DirectoryListing
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.browse.HttpUrlSerializer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import okhttp3.HttpUrl

/**
 * Keeps the directory listings, library items and season details in [file]
 * across restarts, so the library shows at once when the app starts (and is
 * then refreshed from the server). Read once by [start]; written a moment
 * after the last change. Logs under tag `nfvid.Library`.
 */
class LibraryStore(
    private val file: File,
    private val directories: DirectoryRepository,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
) {
    private val restoredSignal = CompletableDeferred<Unit>()

    /** Completes when the saved cache is back in memory (or there was none). */
    val restored: Deferred<Unit> = restoredSignal

    /** Reads the saved cache, then saves after changes. Call once, on the main thread. */
    fun start() {
        scope.launch {
            try {
                restore()
            } finally {
                restoredSignal.complete(Unit)
            }
            combine(directories.changes, library.changes) { a, b -> a + b }
                .drop(1)
                .debounce(SAVE_DELAY_MS)
                .collect { save() }
        }
    }

    private suspend fun restore() {
        val start = SystemClock.elapsedRealtime()
        var readMs = 0L
        val stored = withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            try {
                AtomicFile(file).openRead().buffered().use { JSON.decodeFromStream<StoredLibrary>(it) }
                    .takeIf { it.version == VERSION }
                    .also { readMs = SystemClock.elapsedRealtime() - start }
            } catch (e: IOException) {
                Log.w(TAG, "Could not read the library cache: ${e.message}")
                null
            } catch (e: SerializationException) {
                Log.w(TAG, "Library cache is not readable, starting over: ${e.message}")
                null
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Library cache is not readable, starting over: ${e.message}")
                null
            }
        } ?: return
        val listings = stored.listings.associate { it.url to it.listing }
        directories.restore(stored.listings.map { it.url to it.listing })
        library.restore(
            stored.items.mapNotNull { item -> listings[item.folder.url]?.let { LibraryItem(item.folder, it, item.metadata) } },
            stored.seasons,
        )
        Log.i(
            TAG,
            "Library cache: ${stored.listings.size} listings, ${stored.items.size} items, ${stored.seasons.size} seasons, " +
                "${file.length() / 1024} KB, read in $readMs ms, " +
                "in use ${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} ms after the app started",
        )
    }

    private suspend fun save() {
        val start = SystemClock.elapsedRealtime()
        val stored = StoredLibrary(
            VERSION,
            directories.all().map { (url, listing) -> StoredListing(url, listing) },
            library.allItems().map { StoredItem(it.folder, it.metadata) },
            library.allSeasons(),
        )
        withContext(Dispatchers.IO) {
            val atomic = AtomicFile(file)
            val out = atomic.startWrite()
            try {
                out.buffered().let {
                    JSON.encodeToStream(stored, it)
                    it.flush()
                }
                atomic.finishWrite(out)
            } catch (e: IOException) {
                atomic.failWrite(out)
                Log.w(TAG, "Could not save the library cache: ${e.message}")
                return@withContext
            }
        }
        Log.i(
            TAG,
            "Saved the library cache: ${stored.listings.size} listings, ${stored.items.size} items, " +
                "${stored.seasons.size} seasons, ${file.length() / 1024} KB in ${SystemClock.elapsedRealtime() - start} ms",
        )
    }

    @Serializable
    private class StoredLibrary(
        val version: Int,
        val listings: List<StoredListing>,
        val items: List<StoredItem>,
        val seasons: List<SeasonDetails>,
    )

    /** A listing by the URL it was fetched for (its own URL is the one after redirects). */
    @Serializable
    private class StoredListing(val url: HttpUrl, val listing: DirectoryListing)

    /** An item without its listing, which is among the listings. */
    @Serializable
    private class StoredItem(val folder: LibraryFolder, val metadata: Metadata?)

    private companion object {
        const val TAG = "nfvid.Library"

        /** Raise when the stored classes change incompatibly: an old cache is then dropped. */
        const val VERSION = 1
        const val SAVE_DELAY_MS = 2_000L

        val JSON = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }
    }
}
