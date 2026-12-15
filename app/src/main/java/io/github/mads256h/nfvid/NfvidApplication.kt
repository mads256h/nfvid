package io.github.mads256h.nfvid

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okio.Path.Companion.toOkioPath

class NfvidApplication : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // Reads the saved library while the activity starts, so the home screen can show it at once.
        container.libraryStore.start()
    }

    /**
     * Images load through the shared OkHttpClient, reusing its connections.
     * Downloaded images (posters, fanart, episode stills) stay on disk and are
     * not fetched again (the directory Coil uses by default, larger).
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.httpClient })) }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("coil3_disk_cache").toOkioPath())
                    .maxSizeBytes(IMAGE_CACHE_BYTES)
                    .build()
            }
            .build()

    private companion object {
        const val IMAGE_CACHE_BYTES = 512L * 1024 * 1024
    }
}
