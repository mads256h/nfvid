package io.github.mads256h.nfvid

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory

class NfvidApplication : Application(), SingletonImageLoader.Factory {
    val container by lazy { AppContainer(this) }

    /** Images load through the shared OkHttpClient, reusing its connections. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.httpClient })) }
            .build()
}
