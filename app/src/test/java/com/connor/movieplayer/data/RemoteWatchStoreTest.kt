package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.net.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The watched marker store for catalog rows without a local file. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RemoteWatchStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun markThenRead_isWatched() {
        val store = RemoteWatchStore(context)
        store.markFinished(listOf("course/01-intro.mp4"))
        assertTrue(store.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun unmarkedRelpath_isNotWatched() {
        val store = RemoteWatchStore(context)
        store.markFinished(listOf("course/01-intro.mp4"))
        assertFalse(store.isFinished("course/02-next.mp4"))
    }

    @Test
    fun slashShapeDoesNotSplitTheIdentity() {
        val store = RemoteWatchStore(context)
        store.markFinished(listOf("/course/01-intro.mp4/"))
        assertTrue(store.isFinished("course/01-intro.mp4"))
        assertTrue(store.isFinished("//course/01-intro.mp4"))
    }

    @Test
    fun markIsIdempotent_oneChangePerNewMark() {
        val store = RemoteWatchStore(context)
        val before = store.changes.value
        store.markFinished(listOf("a/01.mp4", "a/02.mp4"))
        assertEquals(before + 1, store.changes.value)
        store.markFinished(listOf("a/01.mp4"))
        assertEquals(before + 1, store.changes.value)
        store.markFinished(listOf("a/03.mp4"))
        assertEquals(before + 2, store.changes.value)
    }

    @Test
    fun blankRelpathsAreIgnored() {
        val store = RemoteWatchStore(context)
        store.markFinished(listOf("", "  ", "/"))
        assertEquals(0L, store.changes.value)
    }

    @Test
    fun marksSurviveAStoreRebuild_restart() {
        val store = RemoteWatchStore(context)
        store.markFinished(listOf("course/01-intro.mp4"))
        val reborn = RemoteWatchStore(context)
        assertTrue(reborn.isFinished("course/01-intro.mp4"))
    }

    @Test
    fun lookupWatched_matchesByFullPathOnly() {
        val server = mapOf(
            "course/01.mp4" to PlaybackState(0L, 1f, "2030-01-02T00:00:00Z", true, emptyList()),
        )
        assertTrue(RemoteWatchStore.lookupWatched(server, "course/01.mp4") != null)
        assertTrue(RemoteWatchStore.lookupWatched(server, "/course/01.mp4/") != null)
        assertTrue(RemoteWatchStore.lookupWatched(server, "other/01.mp4") == null)
        assertTrue(RemoteWatchStore.lookupWatched(server, "course/01.mp4/extra") == null)
        assertTrue(RemoteWatchStore.lookupWatched(server, "") == null)
    }
}
