package io.github.mads256h.nfvid.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl

/**
 * What the player does with DTS audio, for sound bars / receivers that can't
 * play it even though the TV says they can.
 */
enum class DtsOutput(val label: String, val description: String) {
    Passthrough("Pass through", "Sent to the TV / sound bar as it is"),
    Pcm(
        "Decode to PCM",
        "16-bit PCM; stays 5.1 only with tunneled playback (otherwise Android mixes it to stereo), and needs eARC",
    ),
    DolbyDigital(
        "Convert to Dolby Digital",
        "Decoded and encoded to Dolby Digital 5.1 (640 kbit/s), like all other decoded surround audio",
    ),
}

/** Which track type a language list is for. */
enum class LanguageKind { Audio, Subtitles }

/**
 * The player options the user can change.
 *
 * @property tunneling Tunneled playback: the hardware decoder hands frames
 *   straight to the TV's video pipeline instead of through Android's
 *   compositor.
 * @property dtsOutput What to do with DTS audio.
 * @property profile7As81 Play Dolby Vision profile 7 as 8.1 (without its
 *   enhancement layer) where the TV has no profile 7 decoder, so it can play tunneled.
 * @property audioLanguages Preferred audio languages, most preferred first
 *   (ISO 639-1 codes, e.g. "en"). Empty: the file's default track.
 * @property subtitleLanguages Preferred subtitle languages, most preferred
 *   first. Empty: no subtitles, except forced ones in the audio language.
 */
data class PlayerPreferences(
    val tunneling: Boolean = false,
    val dtsOutput: DtsOutput = DtsOutput.Passthrough,
    val profile7As81: Boolean = true,
    val audioLanguages: List<String> = emptyList(),
    val subtitleLanguages: List<String> = emptyList(),
) {
    fun languages(kind: LanguageKind) = when (kind) {
        LanguageKind.Audio -> audioLanguages
        LanguageKind.Subtitles -> subtitleLanguages
    }
}

/** Persists [PlayerPreferences] in DataStore. */
class PlayerSettings(private val store: DataStore<Preferences>) {
    val preferences: Flow<PlayerPreferences> = store.data.map { prefs ->
        PlayerPreferences(
            tunneling = prefs[TUNNELING] ?: false,
            dtsOutput = DtsOutput.entries.firstOrNull { it.name == prefs[DTS_OUTPUT] } ?: DtsOutput.Passthrough,
            profile7As81 = prefs[PROFILE_7_AS_81] ?: true,
            audioLanguages = decode(prefs[AUDIO_LANGUAGES]),
            subtitleLanguages = decode(prefs[SUBTITLE_LANGUAGES]),
        )
    }

    suspend fun setTunneling(enabled: Boolean) {
        store.edit { it[TUNNELING] = enabled }
    }

    suspend fun setDtsOutput(output: DtsOutput) {
        store.edit { it[DTS_OUTPUT] = output.name }
    }

    suspend fun setProfile7As81(enabled: Boolean) {
        store.edit { it[PROFILE_7_AS_81] = enabled }
    }

    suspend fun setLanguages(kind: LanguageKind, languages: List<String>) {
        store.edit { it[key(kind)] = languages.joinToString(",") }
    }

    /** How much to brighten the video at [url] (see DolbyVisionBrightness); 0 if never set. */
    suspend fun brightness(url: HttpUrl): Int = store.data.first()[brightnessKey(url)] ?: 0

    suspend fun setBrightness(url: HttpUrl, level: Int) {
        store.edit { if (level == 0) it.remove(brightnessKey(url)) else it[brightnessKey(url)] = level }
    }

    private companion object {
        val TUNNELING = booleanPreferencesKey("tunneling")
        val DTS_OUTPUT = stringPreferencesKey("dts_output")
        val PROFILE_7_AS_81 = booleanPreferencesKey("dolby_vision_profile_7_as_8_1")
        val AUDIO_LANGUAGES = stringPreferencesKey("audio_languages")
        val SUBTITLE_LANGUAGES = stringPreferencesKey("subtitle_languages")

        fun brightnessKey(url: HttpUrl) = intPreferencesKey("brightness:$url")

        fun key(kind: LanguageKind) = when (kind) {
            LanguageKind.Audio -> AUDIO_LANGUAGES
            LanguageKind.Subtitles -> SUBTITLE_LANGUAGES
        }

        fun decode(value: String?): List<String> = value.orEmpty().split(',').filter { it.isNotBlank() }
    }
}
