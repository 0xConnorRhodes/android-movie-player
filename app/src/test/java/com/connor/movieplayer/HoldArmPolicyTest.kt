package com.connor.movieplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which presses arm the hold-to-brightness gesture. A plain press and
 * hold never arms it. A tap followed by a held second press arms it:
 * the glow plays and the brightness slider arms on that held press.
 * The two-finger tap and hold keeps arming as before.
 */
class HoldArmPolicyTest {
    @Test
    fun plainSingleFingerHoldDoesNotArm() {
        assertFalse(HoldArmPolicy.singleFingerArms(completedTapsBeforePress = 0))
    }

    @Test
    fun tapThenHeldSecondPressArms() {
        assertTrue(HoldArmPolicy.singleFingerArms(completedTapsBeforePress = 1))
    }

    @Test
    fun laterPressInChainAlsoArms() {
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
