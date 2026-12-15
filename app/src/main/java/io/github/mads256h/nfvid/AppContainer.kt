package io.github.mads256h.nfvid

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import io.github.mads256h.nfvid.arr.ArrRepository
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.data.PlayerSettings
import io.github.mads256h.nfvid.data.SourceRepository
import io.github.mads256h.nfvid.data.WatchHistory
import io.github.mads256h.nfvid.library.HomeLibrary
import io.github.mads256h.nfvid.library.LibraryRepository
import io.github.mads256h.nfvid.library.LibraryStore
import io.github.mads256h.nfvid.library.NfoMetadataSource
import io.github.mads256h.nfvid.library.SyncStatus
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

private val Context.settings by preferencesDataStore(name = "settings")
private val Context.watchHistory by preferencesDataStore(name = "watch_history")

/** App-wide singletons. */
class AppContainer(context: Context) {
    /** Shared by directory browsing, metadata, images and streaming, so connections are reused. */
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val sources = SourceRepository(context.settings)
    val playerSettings = PlayerSettings(context.settings)

    /** Resume positions and watched marks. */
    val history = WatchHistory(context.watchHistory)
    val directories = DirectoryRepository(httpClient)

    /** Progress of the background updates of the library. */
    val syncStatus = SyncStatus()

    /** Movie / series metadata, from the nfo files next to the videos. */
    val library = LibraryRepository(directories, listOf(NfoMetadataSource(httpClient)), syncStatus)

    /** The listings and metadata, kept across restarts. */
    val libraryStore = LibraryStore(
        File(context.cacheDir, "library.json"),
        directories,
        library,
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    /** Sonarr / Radarr: search, add and the download queue. */
    val arr = ArrRepository(httpClient, context.settings)

    /** The movies and series of all sources, for the home screen. */
    val home = HomeLibrary(directories, library, syncStatus, libraryStore.restored)
}
