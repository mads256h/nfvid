package io.github.mads256h.nfvid.data

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl

/**
 * How far one video has been watched.
 *
 * @property positionMs Where to resume; 0 when there is nothing to resume.
 * @property durationMs The video's length, as last played (0 if unknown).
 * @property watched Played to the end (or marked as watched).
 * @property updated When this changed (epoch ms), to find the latest.
 */
data class WatchState(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watched: Boolean = false,
    val updated: Long = 0,
) {
    /** How far in the resume position is (0..1); null with nothing to resume. */
    val resumeFraction: Float?
        get() = if (positionMs > 0 && durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else null

    fun encode(): String = "$positionMs,$durationMs,${if (watched) 1 else 0},$updated"

    companion object {
        /** Played this far, a video counts as watched (the rest is mostly credits). */
        const val WATCHED_FRACTION = 0.9

        /** Positions before this are not worth resuming from. */
        const val MIN_RESUME_MS = 30_000L

        fun decode(value: String): WatchState? {
            val parts = value.split(',')
            if (parts.size != 4) return null
            return WatchState(
                positionMs = parts[0].toLongOrNull() ?: return null,
                durationMs = parts[1].toLongOrNull() ?: return null,
                watched = parts[2] == "1",
                updated = parts[3].toLongOrNull() ?: return null,
            )
        }

        /**
         * The state after playback stopped at [positionMs] of [durationMs]:
         * watched near the end, otherwise a resume position (keeping an
         * earlier watched mark, for a rewatch). Null: nothing to keep.
         */
        fun afterPlaying(previous: WatchState?, positionMs: Long, durationMs: Long, now: Long): WatchState? {
            if (durationMs > 0 && positionMs >= durationMs * WATCHED_FRACTION) {
                return WatchState(0, durationMs, watched = true, updated = now)
            }
            val watched = previous?.watched == true
            val position = if (positionMs >= MIN_RESUME_MS) positionMs else 0
            if (position == 0L && !watched) return null
            return WatchState(position, durationMs, watched, now)
        }
    }
}

/**
 * Resume positions and watched marks of videos, keyed by URL, persisted in
 * DataStore. Writes run in their own scope, so they finish after the screen
 * that started them closes. Logs under tag `nfvid.History`.
 */
class WatchHistory(private val store: DataStore<Preferences>) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** All entries by video URL; empty until loaded. */
    val states: StateFlow<Map<String, WatchState>> = store.data
        .map { prefs ->
            buildMap {
                for ((key, value) in prefs.asMap()) {
                    WatchState.decode(value as? String ?: continue)?.let { put(key.name, it) }
                }
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The stored state of [url] (waits for the store to load). */
    suspend fun state(url: HttpUrl): WatchState? = store.data.first()[key(url)]?.let(WatchState::decode)

    /** Records that playback of [url] stopped at [positionMs] of [durationMs]. */
    fun recordPlayback(url: HttpUrl, positionMs: Long, durationMs: Long) {
        update(listOf(url)) { previous ->
            WatchState.afterPlaying(previous, positionMs, durationMs, System.currentTimeMillis()).also {
                if (it?.watched == true && previous?.watched != true) Log.i(TAG, "Watched: $url")
            }
        }
    }

    /** Marks [urls] as watched (dropping resume positions), or forgets them entirely. */
    fun setWatched(urls: Collection<HttpUrl>, watched: Boolean) {
        val now = System.currentTimeMillis()
        update(urls) { previous ->
            if (watched) WatchState(0, previous?.durationMs ?: 0, watched = true, updated = now) else null
        }
    }

    /** Forgets the resume positions of [urls], keeping watched marks. */
    fun clearResume(urls: Collection<HttpUrl>) {
        val now = System.currentTimeMillis()
        update(urls) { previous -> previous?.takeIf { it.watched }?.copy(positionMs = 0, updated = now) }
    }

    private fun update(urls: Collection<HttpUrl>, change: (WatchState?) -> WatchState?) {
        if (urls.isEmpty()) return
        scope.launch {
            store.edit { prefs ->
                for (url in urls) {
                    val key = key(url)
                    when (val next = change(prefs[key]?.let(WatchState::decode))) {
                        null -> prefs.remove(key)
                        else -> prefs[key] = next.encode()
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "nfvid.History"

        fun key(url: HttpUrl) = stringPreferencesKey(url.toString())
    }
}
