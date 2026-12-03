package com.connor.movieplayer.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.BrowseItem
import com.connor.movieplayer.data.PositionStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Legacy positions: builds before the finished marker stored the duration
 * itself as the position when a video ended. A folder open converts those
 * (position at the end of the file) and leaves real in-progress ones alone.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FinishPlayedOutTest {

    private val store = PositionStore(ApplicationProvider.getApplicationContext<Context>())

    private fun media(name: String) = BrowseItem.Media(
        name = name,
        uri = "content://docs/tree/root/document/root%2Fshow%2F$name",
        isVideo = true,
        size = 1L,
        lastModified = 0L,
    )

    @Test
    fun `a position at the end of its file becomes finished, midway stays`() = runBlocking {
        val ended = media("01-ended.mp4")
        val midway = media("02-midway.mp4")
        store.set(ended.uri, 8_000L)
        store.set(midway.uri, 60_000L)
        val probed = mutableListOf<String>()

        val converted = finishPlayedOut(store, listOf(ended, midway)) {
            probed += it
            if (it == ended.uri) 8_000L else 240_000L
        }

        assertEquals(1, converted)
        assertTrue(store.isFinished(ended.uri))
        assertEquals(0L, store.get(ended.uri))
        assertFalse(store.isFinished(midway.uri))
        assertEquals(60_000L, store.get(midway.uri))
        // One probe per positioned video, then the duration is cached: the
        // next open of the folder probes nothing.
        assertEquals(listOf(ended.uri, midway.uri), probed)
        val again = finishPlayedOut(store, listOf(ended, midway)) {
            error("cached duration must be reused")
        }
        assertEquals(0, again)
    }

    @Test
    fun `a file whose duration cannot be read is left alone`() = runBlocking {
        val broken = media("03-broken.mp4")
        store.set(broken.uri, 8_000L)

        val converted = finishPlayedOut(store, listOf(broken)) { null }

        assertEquals(0, converted)
        assertFalse(store.isFinished(broken.uri))
        assertEquals(8_000L, store.get(broken.uri))
    }

    @Test
    fun `folders, unwatched and already finished videos need no probe`() = runBlocking {
        val unwatched = media("04-fresh.mp4")
        val finished = media("05-finished.mp4")
        store.markFinished(finished.uri)

        val converted = finishPlayedOut(
            store,
            listOf(BrowseItem.Dir("season", isEmpty = false), unwatched, finished),
        ) {
            error("nothing to probe")
        }

        assertEquals(0, converted)
    }
}
