package io.github.mads256h.nfvid.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The user's media sources, persisted in DataStore in the order they were added. */
class SourceRepository(private val store: DataStore<Preferences>) {
    val sources: Flow<List<MediaSource>> = store.data.map { decode(it[KEY]) }

    suspend fun add(url: HttpUrl) {
        store.edit { prefs ->
            val current = decode(prefs[KEY])
            if (current.none { it.url == url }) prefs[KEY] = encode(current + MediaSource(url))
        }
    }

    suspend fun remove(url: HttpUrl) {
        store.edit { prefs -> prefs[KEY] = encode(decode(prefs[KEY]).filter { it.url != url }) }
    }

    private companion object {
        val KEY = stringPreferencesKey("sources")

        // One URL per line; a serialized HttpUrl never contains a newline.
        fun encode(sources: List<MediaSource>) = sources.joinToString("\n") { it.url.toString() }

        fun decode(value: String?): List<MediaSource> =
            value.orEmpty().lineSequence().mapNotNull { it.toHttpUrlOrNull() }.map(::MediaSource).toList()
    }
}
