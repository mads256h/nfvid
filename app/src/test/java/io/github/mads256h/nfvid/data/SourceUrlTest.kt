package io.github.mads256h.nfvid.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceUrlTest {
    @Test
    fun addsSchemeAndTrailingSlash() {
        assertEquals("http://server.lan/torrents/", parseSourceUrl(" server.lan/torrents ").toString())
    }

    @Test
    fun keepsDirectoryUrl() {
        assertEquals("https://server.lan:8080/", parseSourceUrl("https://server.lan:8080").toString())
    }

    @Test
    fun dropsQueryAndFragment() {
        assertEquals("http://server.lan/a/", parseSourceUrl("http://server.lan/a/?C=N;O=D#x").toString())
    }

    @Test
    fun rejectsNonHttp() {
        assertNull(parseSourceUrl("ftp://server.lan/"))
        assertNull(parseSourceUrl(""))
        assertNull(parseSourceUrl("http://"))
    }

    @Test
    fun displayName() {
        assertEquals("torrents", MediaSource("http://server.lan/torrents/".toHttpUrl()).displayName)
        assertEquals("server.lan", MediaSource("http://server.lan/".toHttpUrl()).displayName)
    }
}
