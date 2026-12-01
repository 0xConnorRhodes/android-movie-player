package com.connor.movieplayer.player

import com.connor.movieplayer.data.BrowseItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoplayNextTest {

    private fun media(name: String) = BrowseItem.Media(
        name = name,
        uri = "content://docs/tree/root/document/root%2Fshow%2F$name",
        isVideo = true,
        size = 1L,
        lastModified = 0L,
    )

    // FolderListing order: alphanumeric by name, top to bottom.
    private val folder = listOf(media("01-first.mp4"), media("02-second.mp4"), media("10-third.mp4"))

    @Test
    fun `next is the item immediately after the current one`() {
        assertEquals("02-second.mp4", AutoplayNext.nextMedia(folder, folder[0].uri)?.name)
        assertEquals("10-third.mp4", AutoplayNext.nextMedia(folder, folder[1].uri)?.name)
    }

    @Test
    fun `last item has no next - no wrap around`() {
        assertNull(AutoplayNext.nextMedia(folder, folder[2].uri))
    }

    @Test
    fun `single item folder has no next`() {
        val single = listOf(media("only.mp4"))
        assertNull(AutoplayNext.nextMedia(single, single[0].uri))
    }

    @Test
    fun `unknown current and empty folder have no next`() {
        assertNull(AutoplayNext.nextMedia(folder, "content://docs/other"))
        assertNull(AutoplayNext.nextMedia(emptyList(), folder[0].uri))
    }

    @Test
    fun `toggling on in the ended state advances`() {
        assertTrue(AutoplayNext.shouldAdvanceOnToggle(wasOn = false, isOn = true, isEnded = true))
    }

    @Test
    fun `toggling on outside the ended state only arms autoplay`() {
        assertFalse(AutoplayNext.shouldAdvanceOnToggle(wasOn = false, isOn = true, isEnded = false))
    }

    @Test
    fun `toggling off or staying on in the ended state does not advance`() {
        assertFalse(AutoplayNext.shouldAdvanceOnToggle(wasOn = true, isOn = false, isEnded = true))
        assertFalse(AutoplayNext.shouldAdvanceOnToggle(wasOn = true, isOn = true, isEnded = true))
        assertFalse(AutoplayNext.shouldAdvanceOnToggle(wasOn = false, isOn = false, isEnded = true))
    }

    @Test
    fun `natural end auto-advances only when autoplay is on and the player ended`() {
        assertTrue(AutoplayNext.shouldAutoAdvance(autoplayOn = true, isEnded = true))
        assertFalse(AutoplayNext.shouldAutoAdvance(autoplayOn = false, isEnded = true))
        assertFalse(AutoplayNext.shouldAutoAdvance(autoplayOn = true, isEnded = false))
        assertFalse(AutoplayNext.shouldAutoAdvance(autoplayOn = false, isEnded = false))
    }

    @Test
    fun `advance applies only while still ended on the item that ended`() {
        val ended = folder[0].uri
        assertTrue(AutoplayNext.shouldApplyAdvance(ended, ended, isEnded = true))
        assertFalse(AutoplayNext.shouldApplyAdvance(folder[1].uri, ended, isEnded = true))
        assertFalse(AutoplayNext.shouldApplyAdvance(ended, ended, isEnded = false))
        assertFalse(AutoplayNext.shouldApplyAdvance(null, ended, isEnded = true))
    }

    @Test
    fun `parent document id strips the file name`() {
        assertEquals(
            "primary:sync/vids/show",
            AutoplayNext.parentDocumentId("primary:sync/vids/show/01-first.mp4"),
        )
    }

    @Test
    fun `parent document id is null at the tree root`() {
        assertNull(AutoplayNext.parentDocumentId("primary:01-first.mp4"))
    }
}
