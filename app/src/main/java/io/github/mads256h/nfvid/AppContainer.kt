package io.github.mads256h.nfvid

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import io.github.mads256h.nfvid.browse.DirectoryRepository
import io.github.mads256h.nfvid.data.PlayerSettings
import io.github.mads256h.nfvid.data.SourceRepository
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

private val Context.settings by preferencesDataStore(name = "settings")

/** App-wide singletons. */
class AppContainer(context: Context) {
    /** Shared by directory browsing and (later) media streaming, so connections are reused. */
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val sources = SourceRepository(context.settings)
    val playerSettings = PlayerSettings(context.settings)
    val directories = DirectoryRepository(httpClient)
}
