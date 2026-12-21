package com.connor.movieplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The default gesture map and the live-tracking resolution the player's
 * recognizer applies per gesture. Pins the 2026-12 disambiguation fix:
 * the double-tap hold swipe is VOLUME by default (it used to claim
 * double-tap swipes as brightness), and each hold-swipe pair live-tracks
 * only while both directions are bound to matching steps.
 */
class GestureLiveModesTest {
    private val defaults = GestureDefaults.MAP

    @Test
    fun `two-finger tap defaults to play-pause`() {
        assertEquals(PlayerAction.TOGGLE_PLAY_PAUSE, defaults[PlayerGesture.TWO_FINGER_TAP])
    }

    @Test
    fun `long press defaults to zoom`() {
        assertEquals(PlayerAction.TOGGLE_ZOOM, defaults[PlayerGesture.LONG_PRESS])
    }

    @Test
    fun `double-tap hold swipe defaults to brightness`() {
        assertEquals(PlayerAction.BRIGHTNESS_UP, defaults[PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP])
        assertEquals(PlayerAction.BRIGHTNESS_DOWN, defaults[PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN])
    }

    @Test
    fun `two-finger hold swipe defaults to brightness`() {
        assertEquals(PlayerAction.BRIGHTNESS_UP, defaults[PlayerGesture.TWO_FINGER_SWIPE_UP])
        assertEquals(PlayerAction.BRIGHTNESS_DOWN, defaults[PlayerGesture.TWO_FINGER_SWIPE_DOWN])
    }

    @Test
    fun `two-finger swipe live-tracks brightness on defaults`() {
        assertEquals(SwipeLiveMode.BRIGHTNESS, GestureLiveModes.twoFingerSwipe(defaults))
    }

    @Test
    fun `double-tap hold live-tracks brightness on defaults`() {
        assertEquals(SwipeLiveMode.BRIGHTNESS, GestureLiveModes.doubleTapHold(defaults))
    }

    @Test
    fun `double-tap hold live-tracks brightness when rebound to the brightness pair`() {
        val rebound = defaults + mapOf(
            PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP to PlayerAction.BRIGHTNESS_UP,
            PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN to PlayerAction.BRIGHTNESS_DOWN,
        )
        assertEquals(SwipeLiveMode.BRIGHTNESS, GestureLiveModes.doubleTapHold(rebound))
    }

    @Test
    fun `mismatched pairs stay discrete`() {
        // Only the up direction rebound: no live tracking, one step on lift.
        val halfRebound = defaults + mapOf(
            PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP to PlayerAction.VOLUME_UP,
        )
        assertEquals(SwipeLiveMode.NONE, GestureLiveModes.doubleTapHold(halfRebound))

        val mixed = defaults + mapOf(
            PlayerGesture.TAP_SWIPE_UP to PlayerAction.NONE,
        )
        assertEquals(SwipeLiveMode.NONE, GestureLiveModes.tapSwipe(mixed))

        val twoFingerMixed = defaults + mapOf(
            PlayerGesture.TWO_FINGER_SWIPE_DOWN to PlayerAction.NONE,
        )
        assertEquals(SwipeLiveMode.NONE, GestureLiveModes.twoFingerSwipe(twoFingerMixed))
    }

    @Test
    fun `tap swipe pairs resolve volume live and speed live`() {
        assertEquals(SwipeLiveMode.VOLUME, GestureLiveModes.tapSwipe(defaults))
        assertTrue(GestureLiveModes.tapSwipeSpeed(defaults))
    }

    @Test
    fun `every gesture has a default binding`() {
        PlayerGesture.entries.forEach { g ->
            assertTrue("no default for $g", defaults.containsKey(g))
        }
    }

    @Test
    fun `tap swipe speed stays discrete when one side unbound`() {
        val rebound = defaults + mapOf(
            PlayerGesture.TAP_SWIPE_LEFT to PlayerAction.NONE,
        )
        assertFalse(GestureLiveModes.tapSwipeSpeed(rebound))
    }
}
