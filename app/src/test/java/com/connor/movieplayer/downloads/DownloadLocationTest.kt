package com.connor.movieplayer.downloads

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The storage-location decision: toggle state and card presence in,
 * chosen directory out. The card only wins when the toggle is on and
 * a card root exists; everything else falls back to the library root
 * (internal storage).
 */
class DownloadLocationTest {

    private val lib = "file:///storage/emulated/0/Movies"
    private val card = "file:///storage/0000-0000/Android/data/com.connor.movieplayer/files"

    @Test
    fun toggleOnWithCardPresentChoosesTheCard() {
        assertEquals(card, DownloadLocation.choose(true, card, lib))
    }

    @Test
    fun toggleOnWithoutCardFallsBackToInternalStorage() {
        assertEquals(lib, DownloadLocation.choose(true, null, lib))
    }

    @Test
    fun toggleOffChoosesInternalStorageEvenWithCard() {
        assertEquals(lib, DownloadLocation.choose(false, card, lib))
    }

    @Test
    fun noLibraryRootAndNoCardYieldsNull() {
        assertEquals(null, DownloadLocation.choose(false, null, null))
        assertEquals(null, DownloadLocation.choose(true, null, null))
    }

    @Test
    fun toggleOnWithOnlyACardYieldsTheCard() {
        assertEquals(card, DownloadLocation.choose(true, card, null))
    }
}
