package com.connor.movieplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which presses arm the hold-to-brightness gesture. A plain press and
 * hold, and a tap followed by a held press, never arm it: the arming
 * moved to the press after two completed taps (tap, tap, hold). The
 * two-finger tap and hold keeps arming as before.
 */
class HoldArmPolicyTest {
    @Test
    fun plainSingleFingerHoldDoesNotArm() {
        assertFalse(HoldArmPolicy.singleFingerArms(completedTapsBeforePress = 0))
    }

    @Test
    fun tapThenHoldDoesNotArm() {
        assertFalse(HoldArmPolicy.singleFingerArms(completedTapsBeforePress = 1))
    }

    @Test
    fun tapTapHoldArms() {
        assertTrue(HoldArmPolicy.singleFingerArms(completedTapsBeforePress = 2))
    }

    @Test
    fun tapChainPressesSuppressLongPress() {
        assertFalse(HoldArmPolicy.longPressSuppressed(completedTapsBeforePress = 0))
        assertTrue(HoldArmPolicy.longPressSuppressed(completedTapsBeforePress = 1))
        assertTrue(HoldArmPolicy.longPressSuppressed(completedTapsBeforePress = 2))
    }

    @Test
    fun twoFingerHoldArms() {
        assertTrue(HoldArmPolicy.fingersArm(pointerCount = 2))
        assertFalse(HoldArmPolicy.fingersArm(pointerCount = 1))
    }
}
