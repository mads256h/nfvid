package io.github.mads256h.nfvid.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.mads256h.nfvid.R
import io.github.mads256h.nfvid.arr.ArrKind
import io.github.mads256h.nfvid.arr.ArrRepository
import io.github.mads256h.nfvid.arr.ArrServers
import io.github.mads256h.nfvid.data.DtsOutput
import io.github.mads256h.nfvid.data.Language
import io.github.mads256h.nfvid.data.LanguageKind
import io.github.mads256h.nfvid.data.Languages
import io.github.mads256h.nfvid.data.PlayerSettings
import kotlinx.coroutines.launch

private const val ADD_KEY = "add"

private fun LanguageKind.title() = when (this) {
    LanguageKind.Audio -> "Audio languages"
    LanguageKind.Subtitles -> "Subtitle languages"
}

/** Settings: preferred audio / subtitle languages, tunneled playback and the Sonarr / Radarr addresses. */
@Composable
fun SettingsScreen(
    settings: PlayerSettings,
    arr: ArrRepository,
    onOpenLanguages: (LanguageKind) -> Unit,
    onOpenServer: (ArrKind) -> Unit,
) {
    val prefs by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    val servers by arr.servers.collectAsStateWithLifecycle(initialValue = ArrServers())
    val scope = rememberCoroutineScope()
    val focus = rememberListFocus(ready = prefs != null)

    TvScreen {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        val current = prefs ?: return@TvScreen
        val keys = listOf("audio", "subtitles", "tunneling", "dts", "profile7") + ArrKind.entries.map { it.name }
        LazyColumn(state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "audio") {
                ListItem(
                    selected = false,
                    onClick = { onOpenLanguages(LanguageKind.Audio) },
                    headlineContent = { Text(LanguageKind.Audio.title()) },
                    supportingContent = {
                        Text(
                            current.audioLanguages.ifEmpty { null }?.joinToString(", ", transform = Languages::name)
                                ?: "The file's default track",
                        )
                    },
                    modifier = with(focus) { Modifier.trackFocus("audio", keys) },
                )
            }
            item(key = "subtitles") {
                ListItem(
                    selected = false,
                    onClick = { onOpenLanguages(LanguageKind.Subtitles) },
                    headlineContent = { Text(LanguageKind.Subtitles.title()) },
                    supportingContent = {
                        Text(
                            current.subtitleLanguages.ifEmpty { null }?.joinToString(", ", transform = Languages::name)
                                ?: "Off (forced subtitles still show)",
                        )
                    },
                    modifier = with(focus) { Modifier.trackFocus("subtitles", keys) },
                )
            }
            item(key = "tunneling") {
                ListItem(
                    selected = false,
                    onClick = { scope.launch { settings.setTunneling(!current.tunneling) } },
                    headlineContent = { Text("Tunneled playback: ${if (current.tunneling) "on" else "off"}") },
                    supportingContent = {
                        Text("The TV's video pipeline shows the frames itself. Also in the player's stats panel (OK).")
                    },
                    modifier = with(focus) { Modifier.trackFocus("tunneling", keys) },
                )
            }
            item(key = "dts") {
                val output = current.dtsOutput
                ListItem(
                    selected = false,
                    onClick = {
                        val next = DtsOutput.entries[(output.ordinal + 1) % DtsOutput.entries.size]
                        scope.launch { settings.setDtsOutput(next) }
                    },
                    headlineContent = { Text("DTS audio: ${output.label}") },
                    supportingContent = { Text("${output.description}. OK to change.") },
                    modifier = with(focus) { Modifier.trackFocus("dts", keys) },
                )
            }
            item(key = "profile7") {
                ListItem(
                    selected = false,
                    onClick = { scope.launch { settings.setProfile7As81(!current.profile7As81) } },
                    headlineContent = {
                        Text("Dolby Vision profile 7: ${if (current.profile7As81) "play as 8.1" else "play as it is"}")
                    },
                    supportingContent = {
                        Text(
                            if (current.profile7As81) {
                                "Without the enhancement layer, on the TV's profile 8 decoder: can play tunneled. OK to change."
                            } else {
                                "On the TV's first Dolby Vision decoder, which doesn't list profile 7: never tunneled. OK to change."
                            },
                        )
                    },
                    modifier = with(focus) { Modifier.trackFocus("profile7", keys) },
                )
            }
            items(ArrKind.entries, key = { it.name }) { kind ->
                ListItem(
                    selected = false,
                    onClick = { onOpenServer(kind) },
                    headlineContent = { Text(kind.label) },
                    supportingContent = {
                        Text(
                            servers[kind]?.toString() ?: "Not set up: needed to search for and download " +
                                if (kind == ArrKind.Sonarr) "series" else "movies",
                        )
                    },
                    modifier = with(focus) { Modifier.trackFocus(kind.name, keys) },
                )
            }
        }
    }
}

/**
 * The preferred languages of one [kind], in priority order. Select a language
 * to move or remove it.
 */
@Composable
fun LanguagesScreen(kind: LanguageKind, settings: PlayerSettings, onAdd: () -> Unit) {
    val prefs by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    var editing by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val focus = rememberListFocus(ready = prefs != null)

    TvScreen {
        Text(kind.title(), style = MaterialTheme.typography.headlineMedium)
        val languages = prefs?.languages(kind) ?: return@TvScreen
        Text(
            when (kind) {
                LanguageKind.Audio -> "The first language a video has is played. None: the file's default track."

                LanguageKind.Subtitles ->
                    "The first language a video has is shown. None: subtitles are off, " +
                        "except forced ones."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val keys = languages + ADD_KEY
        LazyColumn(state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(languages, key = { _, code -> code }) { index, code ->
                ListItem(
                    selected = false,
                    onClick = { editing = index },
                    headlineContent = { Text("${index + 1}. ${Languages.name(code)}") },
                    modifier = with(focus) { Modifier.trackFocus(code, keys) },
                )
            }
            item(key = ADD_KEY) {
                ListItem(
                    selected = false,
                    onClick = onAdd,
                    headlineContent = { Text("Add language") },
                    leadingContent = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    modifier = with(focus) { Modifier.trackFocus(ADD_KEY, keys) },
                )
            }
        }

        editing?.let { index ->
            fun update(change: MutableList<String>.() -> Unit) {
                editing = null
                val updated = languages.toMutableList().apply(change)
                scope.launch { settings.setLanguages(kind, updated) }
            }
            OptionsDialog(
                title = Languages.name(languages[index]),
                options = buildList {
                    if (index > 0) add("Move up" to { update { add(index - 1, removeAt(index)) } })
                    if (index < languages.lastIndex) add("Move down" to { update { add(index + 1, removeAt(index)) } })
                    add("Remove" to { update { removeAt(index) } })
                    add("Cancel" to { editing = null })
                },
                onDismiss = { editing = null },
            )
        }
    }
}

/** Picks a language to add to the end of the [kind] list. */
@Composable
fun LanguagePickerScreen(kind: LanguageKind, settings: PlayerSettings, onDone: () -> Unit) {
    val prefs by settings.preferences.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val focus = rememberListFocus(ready = prefs != null)

    TvScreen {
        Text("Add ${kind.title().lowercase().removeSuffix("s")}", style = MaterialTheme.typography.headlineMedium)
        val chosen = prefs?.languages(kind) ?: return@TvScreen
        // The suggested languages first, then all of them (keys of the
        // suggested copies are prefixed, as lazy list keys must be unique).
        val suggested = remember(chosen) { Languages.suggested().filter { it.code !in chosen } }
        val available = remember(chosen) { Languages.all.filter { it.code !in chosen } }
        val keys = suggested.map { "suggested-${it.code}" } + available.map { it.code }
        fun add(language: Language) {
            scope.launch {
                settings.setLanguages(kind, chosen + language.code)
                onDone()
            }
        }
        LazyColumn(state = rememberLazyListState(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(suggested, key = { "suggested-${it.code}" }) { language ->
                ListItem(
                    selected = false,
                    onClick = { add(language) },
                    headlineContent = { Text(language.name) },
                    modifier = with(focus) { Modifier.trackFocus("suggested-${language.code}", keys) },
                )
            }
            if (suggested.isNotEmpty()) {
                item(key = "all-header") {
                    Text(
                        "All languages",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(available, key = { it.code }) { language ->
                ListItem(
                    selected = false,
                    onClick = { add(language) },
                    headlineContent = { Text(language.name) },
                    modifier = with(focus) { Modifier.trackFocus(language.code, keys) },
                )
            }
        }
    }
}
