package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Starred folders: toggle, restart persistence, per-folder independence. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class StarredFoldersTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun toggleOn_thenOff_roundTrip() {
        val store = StarredFolders(context)
        assertFalse(store.isStarred("My Course"))

        assertTrue(store.toggle("My Course"))
        assertTrue(store.isStarred("My Course"))

        assertFalse(store.toggle("My Course"))
        assertFalse(store.isStarred("My Course"))
    }

    @Test
    fun starsSurviveAStoreRebuild_restart() {
        val store = StarredFolders(context)
        store.toggle("My Course")
        store.toggle("Courses/Lecture 02")

        val reborn = StarredFolders(context)
        assertTrue(reborn.isStarred("My Course"))
        assertTrue(reborn.isStarred("Courses/Lecture 02"))
    }

    @Test
    fun foldersAreIndependent() {
        val store = StarredFolders(context)
        store.toggle("My Course")
        assertFalse(store.isStarred("Other Course"))
    }

    @Test
    fun slashShapeDoesNotSplitTheIdentity() {
        val store = StarredFolders(context)
        store.toggle("/My Course/")
        assertTrue(store.isStarred("My Course"))
    }

    @Test
    fun theFlowUpdates() = runBlocking {
        val store = StarredFolders(context)
        val seen = mutableListOf<Set<String>>()
        val job = launch(Dispatchers.Unconfined) {
            store.stars.collect { seen.add(it) }
        }
        store.toggle("My Course")
        job.cancel()
        assertEquals(setOf("My Course"), seen.last())
    }
}
