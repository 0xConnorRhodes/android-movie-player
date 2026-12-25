package com.connor.movieplayer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Arming a brightness gesture captures the effective current
 * brightness as the slider's starting value and changes nothing.
 * The window-set case uses the value the app itself set. Manual
 * brightness mode scales the stored raw system value fresh at arm
 * time (it is the real level there). Automatic (adaptive) mode never
 * consults the stored int — ambient adjustments never write it, and
 * no API exposes the level actually applied — so the capture starts
 * from the last brightness the user set inside the app. Regression
 * coverage for the jump on arm, where the slider started from a
 * stale level and the first movement after arming wrote that level
 * to the window: first from a value captured when the player opened,
 * then (under adaptive brightness) from the stored last-manual int.
 */
class BrightnessCaptureTest {

    @Test
    fun windowSetValueIsTheStartingValue() {
        assertEquals(
            0.25f,
            BrightnessCapture.startValue(
                appSetValue = 0.25f,
                rememberedBrightness = 0.45f,
                storedBrightness = 200,
                automaticMode = true,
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
                rememberedBrightness = 0.45f,
                storedBrightness = 200,
                automaticMode = true,
                fallback = 0.9f,
            ),
            0.0001f,
        )
    }

    @Test
    fun adaptiveModeUsesTheRememberedValueNotTheStoredInt() {
        // Adaptive brightness on: the stored SCREEN_BRIGHTNESS int
        // (153, the last manual level) is not the level in effect and
        // is never consulted. The app's own remembered value — here
        // 0.45 — is what the capture starts from.
        assertEquals(
            0.45f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.45f,
                storedBrightness = 153,
                automaticMode = true,
                fallback = 0.5f,
            ),
            0.0001f,
        )
    }

    @Test
    fun adaptiveModeWithoutRememberedValueSkipsTheStoredInt() {
        // No app-set brightness remembered yet: the capture falls back
        // to the caller's current slider state rather than pretending
        // the stored last-manual int is the current level. Two
        // different current values give two different results — the
        // capture never invents a level of its own.
        assertEquals(
            0.5f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = null,
                storedBrightness = 153,
                automaticMode = true,
                fallback = 0.5f,
            ),
            0.0001f,
        )
        assertEquals(
            0.2f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = null,
                storedBrightness = 153,
                automaticMode = true,
                fallback = 0.2f,
            ),
            0.0001f,
        )
    }

    @Test
    fun manualModeScalesTheStoredSystemValue() {
        // Manual brightness mode: the stored raw int IS the level in
        // effect, so the capture starts there. This is the v190
        // manual-mode behavior, unchanged.
        assertEquals(
            51 / 255f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.45f,
                storedBrightness = 51,
                automaticMode = false,
                fallback = 0.9f,
            ),
            0.0001f,
        )
        assertEquals(
            1f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.45f,
                storedBrightness = 255,
                automaticMode = false,
                fallback = 0.9f,
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.45f,
                storedBrightness = 0,
                automaticMode = false,
                fallback = 0.9f,
            ),
            0.0001f,
        )
    }

    @Test
    fun armingWritesNoBrightness() {
        // The capture returns the current level unchanged for every
        // source, so an arm with no swipe after it leaves the
        // brightness exactly where it was, and capturing twice in a
        // row returns the same value both times.
        val windowSet = BrightnessCapture.startValue(
            appSetValue = 0.3f,
            rememberedBrightness = 0.45f,
            storedBrightness = 220,
            automaticMode = true,
            fallback = 0.3f,
        )
        assertEquals(0.3f, windowSet, 0.0001f)
        assertEquals(
            windowSet,
            BrightnessCapture.startValue(
                appSetValue = windowSet,
                rememberedBrightness = 0.45f,
                storedBrightness = 220,
                automaticMode = true,
                fallback = windowSet,
            ),
            0.0001f,
        )
        val fromRemembered = BrightnessCapture.startValue(
            appSetValue = null,
            rememberedBrightness = 0.4f,
            storedBrightness = 64,
            automaticMode = true,
            fallback = 0.9f,
        )
        assertEquals(
            fromRemembered,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.4f,
                storedBrightness = 64,
                automaticMode = true,
                fallback = fromRemembered,
            ),
            0.0001f,
        )
        val fromStored = BrightnessCapture.startValue(
            appSetValue = null,
            rememberedBrightness = 0.4f,
            storedBrightness = 64,
            automaticMode = false,
            fallback = 0.9f,
        )
        assertEquals(
            fromStored,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.4f,
                storedBrightness = 64,
                automaticMode = false,
                fallback = fromStored,
            ),
            0.0001f,
        )
    }

    @Test
    fun failedManualModeReadFallsBackToTheCurrentSliderValue() {
        // In manual mode a failed stored-int read leaves the caller's
        // current slider state: the fallback is the caller's value,
        // never a level the capture invents.
        assertEquals(
            0.2f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.45f,
                storedBrightness = null,
                automaticMode = false,
                fallback = 0.2f,
            ),
            0.0001f,
        )
        assertEquals(
            0.8f,
            BrightnessCapture.startValue(
                appSetValue = null,
                rememberedBrightness = 0.45f,
                storedBrightness = null,
                automaticMode = false,
                fallback = 0.8f,
            ),
            0.0001f,
        )
    }
}
