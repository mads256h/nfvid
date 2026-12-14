package io.github.mads256h.nfvid

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.Modifier
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.lightColorScheme
import io.github.mads256h.nfvid.ui.NfvidApp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as NfvidApplication).container
        // Debug builds only: open the player on a URL from the start, for
        // repeatable playback tests over adb (see PERFORMANCE.md):
        //   adb shell am start -n io.github.mads256h.nfvid/.MainActivity --es play_url <url>
        val playUrl = intent.getStringExtra(EXTRA_PLAY_URL)
            ?.takeIf { applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }
            ?.toHttpUrlOrNull()
        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    NfvidApp(container, onExit = ::finish, playUrl = playUrl)
                }
            }
        }
    }

    private companion object {
        const val EXTRA_PLAY_URL = "play_url"
    }
}
