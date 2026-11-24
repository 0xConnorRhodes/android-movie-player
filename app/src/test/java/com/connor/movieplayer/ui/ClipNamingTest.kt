package com.connor.movieplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** ClipNaming: the auto-generated fallback name and the typed-vs-default save rule. */
class ClipNamingTest {

    @Test
    fun defaultName_stripsExtension_andStampsBothEdges() {
        assertEquals(
            "e2e-testsrc_00-00-00_00-00-15",
            ClipNaming.defaultName("e2e-testsrc.mp4", 0, 15_000),
        )
    }

    @Test
    fun defaultName_keepsDottedTitles_wholeExceptLastExtension() {
        assertEquals(
            "Season.1.E02_01-00-05_01-00-30",
            ClipNaming.defaultName("Season.1.E02.mkv", 3_605_000, 3_630_000),
        )
    }

    @Test
    fun stampsAreZeroPadded_andHoursCarry() {
        assertEquals(
            "movie_00-00-00_01-02-03",
            ClipNaming.defaultName("movie.mp4", 0, 3_723_000),
        )
    }

    @Test
    fun resolveName_typedWins_trimmed() {
        assertEquals("Sample Movie", ClipNaming.resolveName("  Sample Movie  ", "fallback"))
    }

    @Test
    fun resolveName_blankFallsBackToDefault_andDefaultGoesNowhereElse() {
        assertEquals("fallback", ClipNaming.resolveName("", "fallback"))
        assertEquals("fallback", ClipNaming.resolveName("   ", "fallback"))
    }
}
