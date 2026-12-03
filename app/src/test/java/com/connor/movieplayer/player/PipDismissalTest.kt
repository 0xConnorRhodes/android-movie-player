package com.connor.movieplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PipDismissalTest {

    @Test
    fun `dismissing PiP on a lit screen continues playback in the background`() {
        // The X drag: the old behavior stopped playback here; Connor
        // wants the audio to keep playing in the background service.
        assertEquals(
            PipDismissal.Action.CONTINUE_IN_BACKGROUND,
            PipDismissal.actionForActivityStop(
                inPictureInPicture = true, screenInteractive = true
            ),
        )
    }

    @Test
    fun `screen off while floating in PiP leaves the player alone`() {
        // Not a dismissal: the PiP window returns after unlock, and
        // playback already continues untouched (no handoff push either).
        assertEquals(
            PipDismissal.Action.NONE,
            PipDismissal.actionForActivityStop(
                inPictureInPicture = true, screenInteractive = false
            ),
        )
    }

    @Test
    fun `ordinary activity stops leave the player alone`() {
        assertEquals(
            PipDismissal.Action.NONE,
            PipDismissal.actionForActivityStop(
                inPictureInPicture = false, screenInteractive = true
            ),
        )
        assertEquals(
            PipDismissal.Action.NONE,
            PipDismissal.actionForActivityStop(
                inPictureInPicture = false, screenInteractive = false
            ),
        )
    }
}
