package com.connor.movieplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** initialClipWindowMs: default visible span at clip-editor open. */
class TrimWindowTest {

    @Test
    fun defaultSpan_is229Seconds() {
        assertEquals(229_000L, DEFAULT_CLIP_WINDOW_MS)
    }

    @Test
    fun longVideo_opensAtDefaultSpan() {
        assertEquals(229_000L, initialClipWindowMs(3_600_000L))
        assertEquals(229_000L, initialClipWindowMs(240_000L))
        assertEquals(229_000L, initialClipWindowMs(229_000L))
    }

    @Test
    fun shortVideo_opensFittingWholeVideo() {
        assertEquals(120_000L, initialClipWindowMs(120_000L))
        assertEquals(15_000L, initialClipWindowMs(15_000L))
    }
}
