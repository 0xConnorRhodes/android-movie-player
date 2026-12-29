package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The finished marker and how it interacts with resume positions: set at the
 * end of playback and by a finished server snapshot, lifted by a new
 * in-progress position, and never showing a resume position to the row.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PositionStoreTest {

    private val store = PositionStore(ApplicationProvider.getApplicationContext<Context>())
    private val uri = "content://docs/tree/root/document/root%2Fshow%2F01.mp4"

    @Test
    fun `per-file gain obeys the +5 boost ceiling both ways`() {
        // Above the old +2 mark, in range: round-trips exactly.
        store.setGain(uri, 3.5f)
        assertEquals(3.5f, store.getGain(uri)!!, 0f)
        // Above the ceiling: clamps on save.
        store.setGain(uri, 12f)
        assertEquals(5f, store.getGain(uri)!!, 0f)
    }

    @Test
    fun `played to the end marks finished and exposes no resume position`() {
        store.set(uri, 600_000L)

        // PlayerConnection on STATE_ENDED: pushNow(finished = true).
        store.markFinished(uri)

        assertTrue(store.isFinished(uri))
        assertEquals(0L, store.get(uri))
    }

    @Test
    fun `mark played from the long-press menu finishes a part-watched video`() {
        // The menu's write path (markPlayed in MarkPlayed.kt) starts with
        // exactly this store call on a video partway through.
        store.set(uri, 600_000L, durationMs = 2_400_000L)

        store.markFinished(uri)

        assertTrue(store.isFinished(uri))
        assertEquals(0L, store.get(uri))
        // The known duration survives, so the finished sync push can
        // report it the way a natural finish does.
        assertEquals(2_400_000L, store.duration(uri))
    }

    @Test
    fun `server snapshot reporting finished marks it and restarts from 0`() {
        store.set(uri, 600_000L)

        val seekTo = store.adoptServer(uri, finished = true, positionMs = 2_400_000L)

        assertEquals(0L, seekTo)
        assertTrue(store.isFinished(uri))
        assertEquals(0L, store.get(uri))
    }

    @Test
    fun `server snapshot in progress adopts the position and lifts finished`() {
        store.markFinished(uri)

        val seekTo = store.adoptServer(uri, finished = false, positionMs = 900_000L)

        assertEquals(900_000L, seekTo)
        assertFalse(store.isFinished(uri))
        assertEquals(900_000L, store.get(uri))
    }

    @Test
    fun `server snapshot with no meaningful position changes nothing`() {
        store.markFinished(uri)

        assertNull(store.adoptServer(uri, finished = false, positionMs = 800L))

        assertTrue(store.isFinished(uri))
    }

    @Test
    fun `a new in-progress position lifts finished - the video is being rewatched`() {
        store.markFinished(uri)

        store.set(uri, 5_000L)

        assertFalse(store.isFinished(uri))
        assertEquals(5_000L, store.get(uri))
    }

    @Test
    fun `a blip under a second is not progress - finished stands`() {
        store.markFinished(uri)

        store.set(uri, 800L)

        assertTrue(store.isFinished(uri))
        assertEquals(0L, store.get(uri))
    }

    @Test
    fun `a video never played to the end is not finished`() {
        store.set(uri, 5_000L)

        assertFalse(store.isFinished(uri))
        assertEquals(5_000L, store.get(uri))
    }

    @Test
    fun `clear forgets the finished marker with the position`() {
        store.markFinished(uri)

        store.clear(uri)

        assertFalse(store.isFinished(uri))
        assertEquals(0L, store.get(uri))
    }

    @Test
    fun `watch reports a finished video with no resume position`() {
        store.set(uri, 38_000L, durationMs = 240_000L)

        store.markFinished(uri)

        val watch = store.watch(uri)
        assertTrue(watch.finished)
        assertEquals(0L, watch.resumeMs)
    }

    @Test
    fun `watch reports the resume position of a part-watched video`() {
        store.set(uri, 38_000L, durationMs = 240_000L)

        val watch = store.watch(uri)

        assertFalse(watch.finished)
        assertEquals(38_000L, watch.resumeMs)
    }

    @Test
    fun `clearFinished lifts the marker so a rewatch can save progress`() {
        store.set(uri, 38_000L, durationMs = 240_000L)
        store.markFinished(uri)

        store.clearFinished(uri)

        assertFalse(store.isFinished(uri))
        // The rewatch starts from the top and saves fresh progress.
        store.set(uri, 5_000L)
        assertEquals(5_000L, store.get(uri))
    }

    @Test
    fun `set records the duration the player reported`() {
        store.set(uri, 5_000L, durationMs = 2_400_000L)

        assertEquals(2_400_000L, store.duration(uri))
    }

    @Test
    fun `a position within the end tolerance counts as the end`() {
        assertTrue(PositionStore.isAtEnd(positionMs = 8_000L, durationMs = 8_000L))
        assertTrue(PositionStore.isAtEnd(positionMs = 236_000L, durationMs = 240_000L))
        assertFalse(PositionStore.isAtEnd(positionMs = 230_000L, durationMs = 240_000L))
        // Unknown duration (never loaded, live): never "at the end".
        assertFalse(PositionStore.isAtEnd(positionMs = 8_000L, durationMs = 0L))
        assertFalse(PositionStore.isAtEnd(positionMs = 8_000L, durationMs = -9_223_372_036_854_775_807L))
    }
}
