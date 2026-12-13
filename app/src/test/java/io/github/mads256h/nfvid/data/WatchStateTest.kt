package io.github.mads256h.nfvid.data

import io.github.mads256h.nfvid.browse.DirectoryEntry
import io.github.mads256h.nfvid.library.WatchProgress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchStateTest {
    private val hour = 3_600_000L

    @Test
    fun encoding() {
        val state = WatchState(positionMs = 1234, durationMs = hour, watched = true, updated = 99)
        assertEquals(state, WatchState.decode(state.encode()))
        assertNull(WatchState.decode("garbage"))
        assertNull(WatchState.decode("1,2,x"))
    }

    @Test
    fun afterPlaying() {
        // Partway: a resume position.
        val partway = WatchState.afterPlaying(null, positionMs = hour / 3, durationMs = hour, now = 1)!!
        assertEquals(hour / 3, partway.positionMs)
        assertFalse(partway.watched)
        assertEquals(1f / 3, partway.resumeFraction!!, 0.001f)

        // Near the end: watched, nothing to resume.
        val done = WatchState.afterPlaying(partway, positionMs = hour * 95 / 100, durationMs = hour, now = 2)!!
        assertTrue(done.watched)
        assertNull(done.resumeFraction)

        // Barely started: nothing worth keeping...
        assertNull(WatchState.afterPlaying(null, positionMs = 10_000, durationMs = hour, now = 3))
        // ...but a rewatch keeps the watched mark, with its new position.
        val rewatch = WatchState.afterPlaying(done, positionMs = hour / 2, durationMs = hour, now = 4)!!
        assertTrue(rewatch.watched)
        assertEquals(hour / 2, rewatch.positionMs)
        val restarted = WatchState.afterPlaying(rewatch, positionMs = 5_000, durationMs = hour, now = 5)!!
        assertTrue(restarted.watched)
        assertNull(restarted.resumeFraction)
    }

    @Test
    fun progress() {
        val base = "http://server/series/Show/Season 1/"
        val videos = (1..4).map { DirectoryEntry("e$it.mkv", "${base}e$it.mkv".toHttpUrl()) }
        val states = mapOf(
            videos[0].url.toString() to WatchState(watched = true, updated = 1),
            videos[1].url.toString() to WatchState(positionMs = 60_000, durationMs = hour, updated = 3),
            videos[2].url.toString() to WatchState(watched = true, updated = 2),
        )
        val progress = WatchProgress.of(videos, states)
        assertEquals(WatchProgress(2, 4), progress)
        assertEquals(0.5f, progress.fraction)
        assertFalse(progress.complete)
        assertTrue((progress + WatchProgress(2, 2)).let { it.watched == 4 && it.total == 6 })
        assertTrue(WatchProgress(3, 3).complete)
        assertFalse(WatchProgress.NONE.complete)

        // A movie with several files: watched if any is; resumes the latest with a position.
        val movie = WatchProgress.movie(videos, states)!!
        assertTrue(movie.watched)
        assertEquals(60_000, movie.positionMs)
        assertNull(WatchProgress.movie(videos.drop(3), states))

        assertTrue(WatchProgress.anyUnder(videos[0].url.toString().substringBeforeLast('/') + "/", states))
        assertFalse(WatchProgress.anyUnder("http://server/series/Other/", states))
    }
}
