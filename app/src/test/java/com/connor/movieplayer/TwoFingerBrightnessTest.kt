package com.connor.movieplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoFingerBrightnessTest {
    private val height = 1000f
    private val armY = 500f
    private val start = 0.17f

    @Test
    fun `a few millimetres of travel changes brightness at once`() {
        // 10px on a 1000px high view is a small movement, well below the
        // old 20 percent of height commit threshold. It must still apply.
        val result = TwoFingerBrightness.brightness(
            start, armY, armY - 10f, armY - 10f, height,
        )
        assertEquals(0.18f, result, 0.0001f)
    }

    @Test
    fun `moving only one finger changes brightness at once`() {
        // One finger moves up 40px and the other stays still. The focal
        // point moves up 20px, so brightness rises by 0.02.
        val result = TwoFingerBrightness.brightness(
            start, armY, armY - 40f, armY, height,
        )
        assertEquals(0.19f, result, 0.0001f)
        assertTrue(result > start)
    }

    @Test
    fun `moving only the other finger down dims at once`() {
        val result = TwoFingerBrightness.brightness(
            start, armY, armY, armY + 40f, height,
        )
        assertEquals(0.15f, result, 0.0001f)
    }

    @Test
    fun `no movement keeps the start level`() {
        assertEquals(
            start,
            TwoFingerBrightness.brightness(start, armY, armY, armY, height),
            0.0001f,
        )
    }

    @Test
    fun `a full height of travel sweeps the range and clamps`() {
        assertEquals(
            1f,
            TwoFingerBrightness.brightness(start, armY, -500f, -500f, height),
            0.0001f,
        )
        assertEquals(
            PlayerConfig.BrightnessMinValue,
            TwoFingerBrightness.brightness(start, armY, 2000f, 2000f, height),
            0.0001f,
        )
    }
}
