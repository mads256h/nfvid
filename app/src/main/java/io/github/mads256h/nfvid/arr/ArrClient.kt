package io.github.mads256h.nfvid.arr

import android.os.SystemClock
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.coroutines.executeAsync

enum class ArrKind(val label: String) { Sonarr("Sonarr"), Radarr("Radarr") }

/** A Sonarr / Radarr request failed. [message] is meant to be shown to the user. */
class ArrException(override val message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * One Sonarr or Radarr server at [url] (ending in `/`, e.g.
 * `http://server.lan/arr/sonarr/`). The API key is read from the server's
 * `initialize.json`, which serves it while authentication is off for local
 * addresses, so only the URL has to be set up. Logs under tag `nfvid.Arr`.
 */
class ArrClient(private val http: OkHttpClient, val kind: ArrKind, val url: HttpUrl) {
    private val keyLock = Mutex()
    private var apiKey: String? = null

    /** Checks the server: its version. Throws [ArrException]. */
    suspend fun version(): String {
        val status = get("system/status", SystemStatus.serializer())
        return status.version ?: "unknown version"
    }

    suspend fun qualityProfiles(): List<QualityProfile> = get("qualityprofile", ListSerializer(QualityProfile.serializer()))

    suspend fun rootFolders(): List<RootFolder> = get("rootfolder", ListSerializer(RootFolder.serializer()))

    /** Search results, as JSON (sent back when adding) and parsed. */
    internal suspend fun lookup(term: String): List<Pair<JsonObject, LookupItem>> {
        val path = if (kind == ArrKind.Radarr) "movie/lookup" else "series/lookup"
        val array = request(path, mapOf("term" to term)).let { ArrJson.parseToJsonElement(it).jsonArray }
        return array.map { element -> element as JsonObject to ArrJson.decodeFromJsonElement(LookupItem.serializer(), element) }
    }

    /** Adds [item] (a lookup result); returns it as added. */
    internal suspend fun add(item: JsonObject): LookupItem {
        val path = if (kind == ArrKind.Radarr) "movie" else "series"
        return ArrJson.decodeFromString(LookupItem.serializer(), request(path, body = item))
    }

    internal suspend fun queue(): List<QueueRecord> {
        val include = if (kind == ArrKind.Radarr) {
            mapOf("includeMovie" to "true")
        } else {
            mapOf("includeSeries" to "true", "includeEpisode" to "true")
        }
        return get("queue", QueuePage.serializer(), include + ("pageSize" to QUEUE_PAGE_SIZE.toString())).records
    }

    private suspend fun <T> get(path: String, strategy: DeserializationStrategy<T>, query: Map<String, String> = emptyMap()): T =
        try {
            ArrJson.decodeFromString(strategy, request(path, query))
        } catch (e: SerializationException) {
            Log.w(TAG, "${kind.label} $path: unexpected response", e)
            throw ArrException("${kind.label} sent an unexpected response", e)
        }

    /** Sends an API request (POST with [body]) and returns the response; retries once with a fresh key on 401. */
    private suspend fun request(path: String, query: Map<String, String> = emptyMap(), body: JsonElement? = null): String {
        val start = SystemClock.elapsedRealtime()
        var response = call(path, query, body, key(refresh = false))
        if (response.first == 401) response = call(path, query, body, key(refresh = true))
        val (code, text) = response
        val ms = SystemClock.elapsedRealtime() - start
        if (code !in 200..299) {
            val detail = errorDetail(text)
            Log.w(TAG, "${kind.label} ${if (body != null) "POST" else "GET"} $path: HTTP $code in $ms ms: $detail")
            throw ArrException("${kind.label}: ${detail ?: "HTTP $code"}")
        }
        Log.d(TAG, "${kind.label} $path in $ms ms")
        return text
    }

    private suspend fun call(path: String, query: Map<String, String>, body: JsonElement?, key: String): Pair<Int, String> {
        val apiUrl = url.newBuilder().addPathSegments("api/v3/$path").apply {
            query.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(apiUrl).header("X-Api-Key", key).apply {
            if (body != null) post(body.toString().toRequestBody(JSON))
        }.build()
        return fetch(request)
    }

    private suspend fun key(refresh: Boolean): String = keyLock.withLock {
        if (refresh) apiKey = null
        apiKey ?: run {
            val request = Request.Builder().url(url.resolve("initialize.json")!!).build()
            val (code, text) = fetch(request)
            if (code !in 200..299) throw ArrException("${kind.label}: HTTP $code for initialize.json")
            val key = try {
                ArrJson.decodeFromString(Initialize.serializer(), text).apiKey
            } catch (e: SerializationException) {
                throw ArrException("Not a ${kind.label} server (no API key in initialize.json)", e)
            }
            key.also { apiKey = it }
        }
    }

    private suspend fun fetch(request: Request): Pair<Int, String> = try {
        http.newCall(request).executeAsync().use { response ->
            response.code to withContext(Dispatchers.IO) { response.body.string() }
        }
    } catch (e: IOException) {
        Log.w(TAG, "${kind.label} ${request.url.encodedPath}: ${e.message}")
        throw ArrException("Could not reach ${kind.label}: ${e.message ?: e.javaClass.simpleName}", e)
    }

    private fun errorDetail(text: String): String? = try {
        val errors = when (val json = ArrJson.parseToJsonElement(text)) {
            is JsonArray -> json.map { ArrJson.decodeFromJsonElement(ArrError.serializer(), it) }
            is JsonObject -> listOf(ArrJson.decodeFromJsonElement(ArrError.serializer(), json))
            else -> emptyList()
        }
        errors.mapNotNull { it.errorMessage ?: it.message }.distinct().joinToString("; ").ifEmpty { null }
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val TAG = "nfvid.Arr"
        const val QUEUE_PAGE_SIZE = 500
        val JSON = "application/json".toMediaType()
    }
}
