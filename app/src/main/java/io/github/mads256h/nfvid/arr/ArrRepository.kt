package io.github.mads256h.nfvid.arr

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.mads256h.nfvid.data.parseSourceUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/** The Sonarr and Radarr addresses (null: not set up). */
data class ArrServers(val sonarr: HttpUrl? = null, val radarr: HttpUrl? = null) {
    operator fun get(kind: ArrKind): HttpUrl? = if (kind == ArrKind.Sonarr) sonarr else radarr
    val any: Boolean get() = sonarr != null || radarr != null
}

/** Results of a search of both servers; a server that failed has an error instead. */
data class SearchResults(val movies: List<SearchResult>, val series: List<SearchResult>, val errors: List<String>)

/** The last search, kept so returning to the Search tab shows it again. */
data class LastSearch(val term: String, val results: SearchResults)

/** The download queues of both servers. */
data class DownloadQueue(val downloads: List<Download>, val errors: List<String>)

/**
 * Sonarr (series) and Radarr (movies): their addresses (kept in the settings
 * DataStore), searching, adding with the quality profile [QUALITY_PROFILE]
 * (monitored, searched right away) and the download queues. Logs under tag
 * `nfvid.Arr`.
 */
class ArrRepository(private val http: OkHttpClient, private val store: DataStore<Preferences>) {
    val servers: Flow<ArrServers> = store.data.map { prefs ->
        ArrServers(prefs[SONARR]?.toHttpUrlOrNull(), prefs[RADARR]?.toHttpUrlOrNull())
    }

    suspend fun setServer(kind: ArrKind, url: HttpUrl?) {
        store.edit { prefs ->
            val key = if (kind == ArrKind.Sonarr) SONARR else RADARR
            if (url == null) prefs.remove(key) else prefs[key] = url.toString()
        }
    }

    private val searchState = MutableStateFlow<LastSearch?>(null)
    val lastSearch: StateFlow<LastSearch?> = searchState

    private val queueState = MutableStateFlow<DownloadQueue?>(null)

    /** The queue as last fetched by [queue]. */
    val lastQueue: StateFlow<DownloadQueue?> = queueState

    // One client per address, so the API key is fetched once.
    private val clients = HashMap<HttpUrl, ArrClient>()

    fun client(kind: ArrKind, url: HttpUrl): ArrClient = synchronized(clients) {
        clients.getOrPut(url) { ArrClient(http, kind, url) }
    }

    /** Parses a typed server address (scheme optional), or null. */
    fun parseServerUrl(input: String): HttpUrl? = parseSourceUrl(input)

    private suspend fun configured(): List<ArrClient> {
        val servers = servers.first()
        return ArrKind.entries.mapNotNull { kind -> servers[kind]?.let { client(kind, it) } }
    }

    suspend fun search(term: String): SearchResults = coroutineScope {
        val results = configured().map { client ->
            async {
                client.kind to try {
                    Result.success(client.lookup(term).map { (json, item) -> SearchResult.of(client.kind, json, item) })
                } catch (e: ArrException) {
                    Result.failure(e)
                }
            }
        }.map { it.await() }
        val errors = results.mapNotNull { it.second.exceptionOrNull()?.message }
        fun of(kind: ArrKind) = results.firstOrNull { it.first == kind }?.second?.getOrNull().orEmpty()
        Log.i(
            TAG,
            "Search \"$term\": ${of(ArrKind.Radarr).size} movies, ${of(ArrKind.Sonarr).size} series" +
                if (errors.isNotEmpty()) ", errors: $errors" else "",
        )
        SearchResults(of(ArrKind.Radarr), of(ArrKind.Sonarr), errors).also { searchState.value = LastSearch(term, it) }
    }

    /**
     * Adds [result] with the quality profile named [QUALITY_PROFILE] and the
     * server's (first) root folder, monitored, and starts searching for it:
     * a movie, or all missing episodes of a series. Throws [ArrException].
     */
    suspend fun add(result: SearchResult) {
        val url = servers.first()[result.kind] ?: throw ArrException("${result.kind.label} is not set up")
        val client = client(result.kind, url)
        val (profile, root) = coroutineScope {
            val profiles = async { client.qualityProfiles() }
            val roots = async { client.rootFolders() }
            profiles.await() to roots.await()
        }
        val profileId = profile.firstOrNull { it.name.equals(QUALITY_PROFILE, ignoreCase = true) }?.id
            ?: throw ArrException("${result.kind.label} has no quality profile named \"$QUALITY_PROFILE\"")
        val rootPath = root.firstOrNull()?.path ?: throw ArrException("${result.kind.label} has no root folder")
        if (root.size > 1) Log.i(TAG, "${result.kind.label} has ${root.size} root folders, using $rootPath")
        val item = JsonObject(result.json + addOptions(result.kind, profileId, rootPath))
        try {
            client.add(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArrException) {
            Log.w(TAG, "Adding ${result.displayTitle} to ${result.kind.label} failed: ${e.message}")
            throw e
        }
        Log.i(TAG, "Added ${result.displayTitle} to ${result.kind.label} (profile $QUALITY_PROFILE, $rootPath), searching")
        searchState.update { last ->
            fun List<SearchResult>.marked() = map { if (it.key == result.key) it.copy(inArr = true) else it }
            last?.copy(results = last.results.copy(movies = last.results.movies.marked(), series = last.results.series.marked()))
        }
    }

    // Problems already logged, so polling the queue logs each one once.
    private val loggedProblems = HashSet<String>()

    suspend fun queue(): DownloadQueue = coroutineScope {
        val results = configured().map { client ->
            async {
                try {
                    Result.success(Download.group(client.kind, client.queue()))
                } catch (e: ArrException) {
                    Result.failure(e)
                }
            }
        }.map { it.await() }
        val downloads = results.flatMap { it.getOrNull().orEmpty() }
        for (download in downloads.filter { it.problem }) {
            val key = download.key + download.status + download.messages
            if (synchronized(loggedProblems) { loggedProblems.add(key) }) {
                Log.w(
                    TAG,
                    "Download problem: ${download.title} (${download.release}): ${download.status}: " +
                        download.messages.joinToString("; "),
                )
            }
        }
        DownloadQueue(downloads, results.mapNotNull { it.exceptionOrNull()?.message }).also { queueState.value = it }
    }

    /** What is set on the lookup JSON to add it; Sonarr monitors every season itself with monitor = "all". */
    private fun addOptions(kind: ArrKind, profileId: Int, rootPath: String): JsonObject = buildJsonObject {
        put("qualityProfileId", profileId)
        put("rootFolderPath", rootPath)
        put("monitored", true)
        if (kind == ArrKind.Radarr) {
            put("minimumAvailability", "released")
            put(
                "addOptions",
                buildJsonObject {
                    put("monitor", "movieOnly")
                    put("searchForMovie", true)
                },
            )
        } else {
            put("seasonFolder", true)
            put("monitorNewItems", "all")
            put(
                "addOptions",
                buildJsonObject {
                    put("monitor", "all")
                    put("searchForMissingEpisodes", true)
                    put("searchForCutoffUnmetEpisodes", false)
                },
            )
        }
    }

    companion object {
        /** The quality profile every movie and series is added with (set up as the best quality on the server). */
        const val QUALITY_PROFILE = "Any"
        private const val TAG = "nfvid.Arr"
        private val SONARR = stringPreferencesKey("sonarr_url")
        private val RADARR = stringPreferencesKey("radarr_url")
    }
}
