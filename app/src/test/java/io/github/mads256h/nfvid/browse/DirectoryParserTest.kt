package io.github.mads256h.nfvid.browse

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectoryParserTest {
    private val base = "http://server.lan/torrents/".toHttpUrl()

    private fun DirectoryListing.folderNames() = folders.map { it.name }
    private fun DirectoryListing.videoNames() = videos.map { it.name }

    @Test
    fun nginxAutoindex() {
        val html = """
            <html>
            <head><title>Index of /torrents/</title></head>
            <body>
            <h1>Index of /torrents/</h1><hr><pre><a href="../">../</a>
            <a href="Some%20Show%20S01/">Some Show S01/</a>                       01-Dec-2026 10:00       -
            <a href="Movie.2024.2160p.%5BDV%5D.mkv">Movie.2024.2160p.[DV].mkv</a>  01-Dec-2026 10:00  12345678
            <a href="readme.txt">readme.txt</a>                                   01-Dec-2026 10:00     123
            </pre><hr></body>
            </html>
        """.trimIndent()
        val listing = DirectoryParser.parse(html, base)
        assertEquals(listOf("Some Show S01"), listing.folderNames())
        assertEquals(listOf("Movie.2024.2160p.[DV].mkv"), listing.videoNames())
        assertEquals("http://server.lan/torrents/Some%20Show%20S01/", listing.folders[0].url.toString())
        assertEquals(1, listing.otherFileCount)
    }

    @Test
    fun apacheFancyIndex() {
        val dir = "http://server.lan/torrents/Show/".toHttpUrl()
        val html = """
            <table>
            <tr><th><img src="/icons/blank.gif" alt="[ICO]"></th><th><a href="?C=N;O=D">Name</a></th><th><a href="?C=M;O=A">Last modified</a></th></tr>
            <tr><td><img src="/icons/back.gif" alt="[PARENTDIR]"></td><td><a href="/torrents/">Parent Directory</a></td></tr>
            <tr><td><a href="Episode%2010.mkv"><img src="/icons/movie.gif" alt="[VID]"></a></td><td><a href="Episode%2010.mkv">Episode 10.mkv</a></td></tr>
            <tr><td><a href="Episode%202.mkv"><img src="/icons/movie.gif" alt="[VID]"></a></td><td><a href="Episode%202.mkv">Episode 2.mkv</a></td></tr>
            <tr><td><img src="/icons/movie.gif" alt="[VID]"></td><td><a href="Episode%201.MKV">Episode 1.MKV</a></td></tr>
            <tr><td><img src="/icons/folder.gif" alt="[DIR]"></td><td><a href="Extras/">Extras/</a></td></tr>
            <tr><td><img src="/icons/text.gif" alt="[TXT]"></td><td><a href="Episode%201.srt">Episode 1.srt</a></td></tr>
            </table>
        """.trimIndent()
        val listing = DirectoryParser.parse(html, dir)
        assertEquals(listOf("Extras"), listing.folderNames())
        assertEquals(listOf("Episode 1.MKV", "Episode 2.mkv", "Episode 10.mkv"), listing.videoNames())
        assertEquals(1, listing.otherFileCount)
    }

    @Test
    fun lighttpdDirlisting() {
        val html = """
            <table summary="Directory Listing">
            <tbody>
            <tr class="d"><td class="n"><a href="../">..</a>/</td><td class="m">&nbsp;</td></tr>
            <tr class="d"><td class="n"><a href="b%20folder/">b folder</a>/</td></tr>
            <tr class="d"><td class="n"><a href="A%20folder/">A folder</a>/</td></tr>
            <tr><td class="n"><a href="clip.mp4">clip.mp4</a></td></tr>
            </tbody>
            </table>
        """.trimIndent()
        val listing = DirectoryParser.parse(html, base)
        assertEquals(listOf("A folder", "b folder"), listing.folderNames())
        assertEquals(listOf("clip.mp4"), listing.videoNames())
    }

    @Test
    fun ignoresLinksThatAreNotDirectChildren() {
        val html = """
            <a href="http://other.lan/torrents/x.mkv">other host</a>
            <a href="https://server.lan/torrents/x.mkv">other scheme</a>
            <a href="/elsewhere/x.mkv">other path</a>
            <a href="a/b.mkv">grandchild</a>
            <a href="a/b/">grandchild folder</a>
            <a href="#top">fragment</a>
            <a href="./">self</a>
            <a href="x.mkv?download=1">query</a>
            <a href="http://server.lan/torrents/ok.mkv">absolute ok</a>
            <a href="/torrents/ok2.mkv">root-relative ok</a>
        """.trimIndent()
        val listing = DirectoryParser.parse(html, base)
        assertEquals(emptyList<String>(), listing.folderNames())
        assertEquals(listOf("ok.mkv", "ok2.mkv"), listing.videoNames())
        assertEquals(0, listing.otherFileCount)
    }

    @Test
    fun serverRoot() {
        val root = "http://server.lan/".toHttpUrl()
        val html = """<a href="movies/">movies/</a><a href="a.mkv">a.mkv</a><a href="../">up</a>"""
        val listing = DirectoryParser.parse(html, root)
        assertEquals(listOf("movies"), listing.folderNames())
        assertEquals(listOf("a.mkv"), listing.videoNames())
    }

    @Test
    fun naturalOrder() {
        val sorted = listOf("ep10", "Ep2", "ep1", "ep02b", "ep", "b", "A").sortedWith(NaturalOrder)
        assertEquals(listOf("A", "b", "ep", "ep1", "Ep2", "ep02b", "ep10"), sorted)
    }
}
