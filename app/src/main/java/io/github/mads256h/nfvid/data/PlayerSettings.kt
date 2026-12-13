package io.github.mads256h.nfvid.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Player options the user can change, persisted in DataStore. */
class PlayerSettings(private val store: DataStore<Preferences>) {
    /**
     * Tunneled playback: the hardware decoder hands frames straight to the
     * TV's video pipeline instead of through Android's compositor. Off by
     * default; toggled from the player's stats panel.
     */
    val tunneling: Flow<Boolean> = store.data.map { it[TUNNELING] ?: false }

    suspend fun setTunneling(enabled: Boolean) {
        store.edit { it[TUNNELING] = enabled }
    }

    private companion object {
        val TUNNELING = booleanPreferencesKey("tunneling")
    }
}
