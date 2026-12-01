package com.connor.movieplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkSelectionTest {
    @Test
    fun toggleAddsThenRemoves() {
        var s = emptySet<String>()
        s = toggleSelected(s, "a.mp4")
        assertEquals(setOf("a.mp4"), s)
        s = toggleSelected(s, "b.mp4")
        s = toggleSelected(s, "c.mp4")
        assertEquals(3, s.size)
        s = toggleSelected(s, "b.mp4")
        assertEquals(setOf("a.mp4", "c.mp4"), s)
        s = toggleSelected(s, "a.mp4")
        s = toggleSelected(s, "c.mp4")
        assertTrue(s.isEmpty())
    }
}
