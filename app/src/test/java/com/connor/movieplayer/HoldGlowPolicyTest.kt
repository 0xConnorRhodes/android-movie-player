package com.connor.movieplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the hold glow animation may play. Visual only: this policy
 * decides whether the glow is shown, never whether a hold arms or
 * fires. A single tap and hold on its own shows no glow. The glow
 * plays only on the held second press of a single-finger tap chain.
 * The two-finger tap and hold keeps its glow.
 */
class HoldGlowPolicyTest {
    @Test
    fun singleTapAndHoldShowsNoGlow() {
        assertFalse(HoldGlowPolicy.plays(completedTapsBeforePress = 0, pointerCount = 1))
    }

    @Test
    fun heldSecondPressPlaysGlow() {
        assertTrue(HoldGlowPolicy.plays(completedTapsBeforePress = 1, pointerCount = 1))
    }

    @Test
    fun laterPressInChainPlaysGlow() {
        assertTrue(HoldGlowPolicy.plays(completedTapsBeforePress = 2, pointerCount = 1))
    }

    @Test
    fun twoFingerHoldKeepsGlow() {
        assertTrue(HoldGlowPolicy.plays(completedTapsBeforePress = 0, pointerCount = 2))
        assertTrue(HoldGlowPolicy.plays(completedTapsBeforePress = 1, pointerCount = 2))
    }
}
