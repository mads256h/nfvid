package io.github.mads256h.nfvid.browse

import android.os.SystemClock
import android.util.Log
import io.github.mads256h.nfvid.data.asDirectory
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync

/** A directory could not be listed. [message] is meant to be shown to the user. */
class BrowseException(override val message: String, cause: Throwable? = null) : Exception(message, cause)

/** Fetches and parses HTTP directory listings, keeping recent ones in memory. */
class DirectoryRepository(private val client: OkHttpClient) {
    private val cache = object : LinkedHashMap<HttpUrl, DirectoryListing>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HttpUrl, DirectoryListing>) =
            size > CACHE_SIZE
    }

    /** The last listing fetched for [url], if still cached. */
    fun cached(url: HttpUrl): DirectoryListing? = synchronized(cache) { cache[url] }

    /** Fetches [url] from the server. Throws [BrowseException] on failure. */
    suspend fun fetch(url: HttpUrl): DirectoryListing {
        val start = SystemClock.elapsedRealtime()
        val request = Request.Builder().url(url).header("Accept", "text/html").build()
        val (finalUrl, html) = try {
            client.newCall(request).executeAsync().use { response ->
                if (!response.isSuccessful) {
                    throw BrowseException("HTTP ${response.code} ${response.message}".trim())
                }
                val type = response.body.contentType()
                if (type != null && type.subtype != "html") {
                    throw BrowseException("Not a directory listing (${type.type}/${type.subtype})")
                }
                // Relative links resolve against the URL after redirects.
                response.request.url.asDirectory() to withContext(Dispatchers.IO) { response.body.string() }
            }
        } catch (e: BrowseException) {
            Log.w(TAG, "Listing $url failed: ${e.message}")
            throw e
        } catch (e: IOException) {
            val message = describe(e)
            Log.w(TAG, "Listing $url failed: $message", e)
            throw BrowseException(message, e)
        }
        val fetchedMs = SystemClock.elapsedRealtime() - start

        val listing = withContext(Dispatchers.Default) { DirectoryParser.parse(html, finalUrl) }
        val totalMs = SystemClock.elapsedRealtime() - start
        val summary = "Listed $url in $totalMs ms (fetch $fetchedMs ms, ${html.length} chars): " +
            "${listing.folders.size} folders, ${listing.videos.size} videos, ${listing.otherFileCount} other files"
        if (totalMs > SLOW_LISTING_MS) Log.w(TAG, "Slow listing: $summary") else Log.i(TAG, summary)

        synchronized(cache) { cache[url] = listing }
        return listing
    }

    /** Size and modification time of the file at [url]; null if the server does not say. */
    suspend fun fileInfo(url: HttpUrl): FileInfo? = try {
        client.newCall(Request.Builder().url(url).head().build()).executeAsync().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "HEAD $url: HTTP ${response.code}")
                null
            } else {
                FileInfo(response.header("Content-Length")?.toLongOrNull(), response.headers.getInstant("Last-Modified"))
            }
        }
    } catch (e: IOException) {
        Log.w(TAG, "HEAD $url failed: ${describe(e)}")
        null
    }

    private fun describe(e: IOException): String = when (e) {
        is UnknownHostException -> "Unknown host: ${e.message}"
        is ConnectException -> "Could not connect: ${e.message}"
        is SocketTimeoutException -> "The server did not respond in time"
        else -> e.message ?: e.javaClass.simpleName
    }

    private companion object {
        const val TAG = "nfvid.Browse"
        const val CACHE_SIZE = 512
        const val SLOW_LISTING_MS = 2_000L
    }
}
