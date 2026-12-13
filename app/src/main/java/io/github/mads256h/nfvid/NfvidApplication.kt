package io.github.mads256h.nfvid

import android.app.Application

class NfvidApplication : Application() {
    val container by lazy { AppContainer(this) }
}
