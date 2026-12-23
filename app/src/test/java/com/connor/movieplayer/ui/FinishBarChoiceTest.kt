package com.connor.movieplayer.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The finish bar's three choices: Remove download runs only the
 * local delete, Delete everywhere runs only the server-plus-local
 * delete, and dismissing runs neither.
 */
@RunWith(RobolectricTestRunner::class)
class FinishBarChoiceTest {

    private class Recorder {
        val removed = mutableListOf<String>()
        val deletedEverywhere = mutableListOf<String>()
        val remove: suspend (String) -> Unit = { removed += it }
        val delete: suspend (String) -> Unit = { deletedEverywhere += it }
    }

    @Test
    fun removeDownloadRunsOnlyTheLocalDelete() = runBlocking {
        val rec = Recorder()
        applyFinishBarChoice(
            FinishBarChoice.REMOVE_DOWNLOAD, "Shows/Example.mp4",
            removeDownload = rec.remove,
            deleteEverywhere = rec.delete,
        )
        assertEquals(listOf("Shows/Example.mp4"), rec.removed)
        assertEquals(emptyList<String>(), rec.deletedEverywhere)
    }

    @Test
    fun deleteEverywhereRunsOnlyTheEverywhereDelete() = runBlocking {
        val rec = Recorder()
        applyFinishBarChoice(
            FinishBarChoice.DELETE_EVERYWHERE, "Shows/Example.mp4",
            removeDownload = rec.remove,
            deleteEverywhere = rec.delete,
        )
        assertEquals(emptyList<String>(), rec.removed)
        assertEquals(listOf("Shows/Example.mp4"), rec.deletedEverywhere)
    }

    @Test
    fun dismissRunsNeitherDelete() = runBlocking {
        val rec = Recorder()
        applyFinishBarChoice(
            FinishBarChoice.DISMISS, "Shows/Example.mp4",
            removeDownload = rec.remove,
            deleteEverywhere = rec.delete,
        )
        assertEquals(emptyList<String>(), rec.removed)
        assertEquals(emptyList<String>(), rec.deletedEverywhere)
    }
}
