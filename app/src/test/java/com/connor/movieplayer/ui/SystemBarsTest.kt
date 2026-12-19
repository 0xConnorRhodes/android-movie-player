package com.connor.movieplayer.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The system-bar decision and its reapply points: a foreground regain
 * (resume, focus) re-hides the bars while full screen is on — including
 * AGAIN after a device has re-shown them behind the app's back — and
 * never hides them when the user explicitly chose non-fullscreen.
 */
class SystemBarsTest {

    private class Recording {
        var hides = 0
        var shows = 0
        val bars = SystemBars(hide = { hides++ }, show = { shows++ })
    }

    @Test
    fun decideHidden_hides() {
        val r = Recording()
        r.bars.decide(hidden = true)
        assertTrue(r.hides >= 1)
    }

    @Test
    fun decideShown_shows_andNeverHides() {
        val r = Recording()
        r.bars.decide(hidden = false)
        assertTrue(r.shows >= 1)
        assertTrue(r.hides == 0)
    }

    @Test
    fun resumeRegain_reappliesTheHide_fullScreenDefault() {
        val r = Recording()
        r.bars.decide(hidden = true)
        val hidAt = r.hides
        // Device re-showed the bars behind the app's back; nothing about
        // the decision changed. ON_RESUME / focus gain re-applies anyway.
        r.bars.apply()
        r.bars.apply()
        assertTrue("resume must re-hide (was $hidAt, now ${r.hides})", r.hides > hidAt)
    }

    @Test
    fun resumeRegain_neverHides_afterExplicitNonFullscreen() {
        val r = Recording()
        r.bars.decide(hidden = true)
        r.bars.decide(hidden = false) // the toolbar toggle: user wants bars
        val hidAt = r.hides
        val showedAt = r.shows
        r.bars.apply()
        r.bars.apply()
        assertTrue("no hide may come back after the manual-out", r.hides == hidAt)
        assertTrue(r.shows > showedAt)
    }

    @Test
    fun toggleBackIn_hidesAgain() {
        val r = Recording()
        r.bars.decide(hidden = true)
        r.bars.decide(hidden = false)
        r.bars.decide(hidden = true)
        assertTrue(r.hides >= 2)
    }

    @Test
    fun decisionSurvivesRegains_noStateReset() {
        val r = Recording()
        r.bars.decide(hidden = true)
        for (i in 1..3) r.bars.apply()
        assertTrue(r.bars.wantHidden)
        assertFalse(
            "a regain must not flip the standing decision",
            !r.bars.wantHidden,
        )
    }
}
