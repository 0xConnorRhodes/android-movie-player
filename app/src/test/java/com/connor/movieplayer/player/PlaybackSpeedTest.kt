package com.connor.movieplayer.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedTest {

    @Test
    fun `session speed carries to the next item over its saved speed`() {
        // The autoplay bug: 1.4x set on the first video, the next file's
        // own saved speed is the 1x default, and 1x is what used to play.
        assertEquals(1.4f, PlaybackSpeed.forNewItem(sessionSpeed = 1.4f, savedSpeed = 1f), 0f)
        assertEquals(1.4f, PlaybackSpeed.forNewItem(sessionSpeed = 1.4f, savedSpeed = 1.75f), 0f)
    }

    @Test
    fun `first item of a session uses its per-file saved speed`() {
        assertEquals(1.75f, PlaybackSpeed.forNewItem(sessionSpeed = null, savedSpeed = 1.75f), 0f)
        assertEquals(1f, PlaybackSpeed.forNewItem(sessionSpeed = null, savedSpeed = 1f), 0f)
    }
}
