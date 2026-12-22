package com.connor.movieplayer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shared brightness hold duration: one setting drives both
 * arming gestures (the two-finger tap-and-hold and the single-finger
 * tap then tap-and-hold again).
 */
class BrightnessHoldTest {
    @Test
    fun defaultEqualsThePreviouslyHardCodedTwoFingerDuration() {
        assertEquals(500L, BrightnessHold.DEFAULT_MS)
    }

    @Test
    fun changedValueIsWhatBothArmingPathsUse() {
        assertEquals(750L, BrightnessHold.twoFingerArmMs(750L))
        assertEquals(750L, BrightnessHold.singleFingerArmMs(750L))
        assertEquals(
            BrightnessHold.twoFingerArmMs(750L),
            BrightnessHold.singleFingerArmMs(750L),
        )
    }

    @Test
    fun defaultIsWhatBothArmingPathsUse() {
        assertEquals(
            BrightnessHold.DEFAULT_MS,
            BrightnessHold.twoFingerArmMs(BrightnessHold.DEFAULT_MS),
        )
        assertEquals(
            BrightnessHold.DEFAULT_MS,
            BrightnessHold.singleFingerArmMs(BrightnessHold.DEFAULT_MS),
        )
    }

    @Test
    fun outOfRangeValuesClampToTheAcceptedRange() {
        assertEquals(BrightnessHold.MIN_MS, BrightnessHold.coerced(0L))
        assertEquals(BrightnessHold.MIN_MS, BrightnessHold.twoFingerArmMs(1L))
        assertEquals(BrightnessHold.MAX_MS, BrightnessHold.coerced(60_000L))
        assertEquals(BrightnessHold.MAX_MS, BrightnessHold.singleFingerArmMs(60_000L))
        assertEquals(BrightnessHold.MIN_MS, BrightnessHold.coerced(BrightnessHold.MIN_MS))
        assertEquals(BrightnessHold.MAX_MS, BrightnessHold.coerced(BrightnessHold.MAX_MS))
    }
}
