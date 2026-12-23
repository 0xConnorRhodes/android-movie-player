package com.connor.movieplayer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Arming a brightness gesture captures the effective current
 * brightness as the slider's starting value and changes nothing.
 * The window-set case uses the value the app itself set. The
 * system-setting case scales the raw system value fresh at arm
 * time. Regression coverage for the jump on arm, where the slider
 * started from a value captured when the player opened and the
 * first movement after arming wrote that stale level to the window.
 */
class BrightnessCaptureTest {

    @Test
    fun windowSetValueIsTheStartingValue() {
        assertEquals(
            0.25f,
            BrightnessCapture.startValue(
                appSetValue = 0.25f,
                systemBrightness = 200,
                fallback = 0.9f,
            ),
            0.0001f,
        )
    }

    @Test
    fun windowSetValueBelowTheScreenMinimumIsKept() {
        // The negative range is the dim overlay below the screen
        // minimum. A capture that clamped it to 0 would brighten
        // the screen on the first movement after arming.
        assertEquals(
            -0.4f,
            BrightnessCapture.startValue(
                appSetValue = -0.4f,
                systemBrightness = 200,
                fallback = 0.9f,
            ),
            0.0001f,
        )
    }

    @Test
    fun systemSettingIsScaledIntoTheSliderRange() {
        assertEquals(
            51 / 255f,
            BrightnessCapture.startValue(
                appSetValue = null,
                systemBrightness = 51,
                fallback = 0.9f,
            ),
            0.0001f,
        )
        assertEquals(
            1f,
            BrightnessCapture.startValue(
                appSetValue = null,
                systemBrightness = 255,
                fallback = 0.9f,
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            BrightnessCapture.startValue(
                appSetValue = null,
                systemBrightness = 0,
                fallback = 0.9f,
            ),
            0.0001f,
        )
    }

    @Test
    fun armingWritesNoBrightness() {
        // The capture returns the current level unchanged for both
        // sources, so an arm with no swipe after it leaves the
        // brightness exactly where it was, and capturing twice in a
        // row returns the same value both times.
        val windowSet = BrightnessCapture.startValue(
            appSetValue = 0.3f,
            systemBrightness = 220,
            fallback = 0.3f,
        )
        assertEquals(0.3f, windowSet, 0.0001f)
        assertEquals(
            windowSet,
            BrightnessCapture.startValue(
                appSetValue = windowSet,
                systemBrightness = 220,
                fallback = windowSet,
            ),
            0.0001f,
        )
        val fromSystem = BrightnessCapture.startValue(
            appSetValue = null,
            systemBrightness = 64,
            fallback = 0.9f,
        )
        assertEquals(
            fromSystem,
            BrightnessCapture.startValue(
                appSetValue = fromSystem,
                systemBrightness = 64,
                fallback = fromSystem,
            ),
            0.0001f,
        )
    }

    @Test
    fun failedSystemReadFallsBackToTheCurrentSliderValue() {
        // The fallback is the caller's current value, never a level
        // the capture invents: two different current values give two
        // different results.
        assertEquals(
            0.2f,
            BrightnessCapture.startValue(
                appSetValue = null,
                systemBrightness = null,
                fallback = 0.2f,
            ),
            0.0001f,
        )
        assertEquals(
            0.8f,
            BrightnessCapture.startValue(
                appSetValue = null,
                systemBrightness = null,
                fallback = 0.8f,
            ),
            0.0001f,
        )
    }
}
