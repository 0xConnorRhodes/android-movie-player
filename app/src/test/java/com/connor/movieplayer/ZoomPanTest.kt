package com.connor.movieplayer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The zoom/pan transform rules behind the player gestures. PlayerScreen
 * delegates every zoom and pan change to [ZoomPan], so these tests pin
 * the behavior the screen actually runs:
 *
 * - Zoom lock freezes the transform: pinch, pan, and the toggle-zoom
 *   action all leave the scale and offset exactly as they were.
 * - With the lock off, pinch and pan apply as they always have.
 * - A tap-swipe is an adjustment gesture, never a pan: while zoomed, a
 *   tap-swipe leaves the pan offset unchanged, and a plain drag (no
 *   tap before it) still pans.
 * - With the lock on, the tap-and-hold zoom toggle does not change
 *   the zoom scale; with the lock off, it works as before.
 */
class ZoomPanTest {

    private val w = 1000f
    private val h = 2000f
    private val cx = w / 2f
    private val cy = h / 2f

    /** A picture zoomed to 2x and panned off-center. */
    private val zoomed = ZoomPan.Transform(zoom = 2f, panX = 100f, panY = -50f)

    private fun assertTransform(
        expected: ZoomPan.Transform,
        actual: ZoomPan.Transform,
    ) {
        assertEquals(expected.zoom, actual.zoom, 0.001f)
        assertEquals(expected.panX, actual.panX, 0.001f)
        assertEquals(expected.panY, actual.panY, 0.001f)
    }

    // ---- Zoom lock: pinch and pan are rejected ----

    @Test
    fun `pinch with the lock on leaves scale and offset unchanged`() {
        val out = ZoomPan.pinch(
            zoomed,
            scaleFactor = 1.5f,
            focalX = 600f, focalY = 900f,
            prevFocalX = 550f, prevFocalY = 950f,
            centerX = cx, centerY = cy, w = w, h = h,
            locked = true,
        )
        assertTransform(zoomed, out)
    }

    @Test
    fun `pan with the lock on leaves the offset unchanged`() {
        val out = ZoomPan.pan(
            zoomed, dx = 80f, dy = -120f, w = w, h = h,
            locked = true, tapSwipe = false,
        )
        assertTransform(zoomed, out)
    }

    // ---- Lock off: pinch and pan apply as before ----

    @Test
    fun `pinch with the lock off scales around the focal point`() {
        // Focal point at the center and not moving: the scale doubles
        // (clamped by MaxZoom headroom) and the pan scales with it.
        val out = ZoomPan.pinch(
            zoomed,
            scaleFactor = 1.5f,
            focalX = cx, focalY = cy,
            prevFocalX = cx, prevFocalY = cy,
            centerX = cx, centerY = cy, w = w, h = h,
            locked = false,
        )
        assertEquals(3f, out.zoom, 0.001f)
        // T' = focal - C - (Z'/Z) * (prevFocal - C - T) = 1.5 * T.
        assertEquals(150f, out.panX, 0.001f)
        assertEquals(-75f, out.panY, 0.001f)
    }

    @Test
    fun `pinch out to 1x resets the offset`() {
        val out = ZoomPan.pinch(
            zoomed,
            scaleFactor = 0.4f,
            focalX = cx, focalY = cy,
            prevFocalX = cx, prevFocalY = cy,
            centerX = cx, centerY = cy, w = w, h = h,
            locked = false,
        )
        assertTransform(ZoomPan.Transform(1f, 0f, 0f), out)
    }

    @Test
    fun `pan with the lock off moves the offset and clamps at the edges`() {
        val out = ZoomPan.pan(
            zoomed, dx = 80f, dy = -120f, w = w, h = h,
            locked = false, tapSwipe = false,
        )
        assertEquals(180f, out.panX, 0.001f)
        assertEquals(-170f, out.panY, 0.001f)

        // At 2x on a 1000x2000 view the offset may wander at most
        // (2-1)*size/2 = 500x1000.
        val clamped = ZoomPan.pan(
            zoomed, dx = 10_000f, dy = -10_000f, w = w, h = h,
            locked = false, tapSwipe = false,
        )
        assertEquals(500f, clamped.panX, 0.001f)
        assertEquals(-1000f, clamped.panY, 0.001f)
    }

    @Test
    fun `pan at 1x is a no-op`() {
        val flat = ZoomPan.Transform(1f, 0f, 0f)
        val out = ZoomPan.pan(
            flat, dx = 80f, dy = 80f, w = w, h = h,
            locked = false, tapSwipe = false,
        )
        assertTransform(flat, out)
    }

    // ---- Tap-swipe never pans; a plain drag still does ----

    @Test
    fun `tap swipe while zoomed leaves the pan offset unchanged`() {
        // The volume tap-swipe (vertical) and the speed tap-swipe
        // (horizontal) both go through the same pan step; neither may
        // move the picture.
        val vertical = ZoomPan.pan(
            zoomed, dx = 0f, dy = -300f, w = w, h = h,
            locked = false, tapSwipe = true,
        )
        assertTransform(zoomed, vertical)

        val horizontal = ZoomPan.pan(
            zoomed, dx = 300f, dy = 0f, w = w, h = h,
            locked = false, tapSwipe = true,
        )
        assertTransform(zoomed, horizontal)
    }

    @Test
    fun `plain drag while zoomed still pans`() {
        val out = ZoomPan.pan(
            zoomed, dx = 40f, dy = 60f, w = w, h = h,
            locked = false, tapSwipe = false,
        )
        assertEquals(140f, out.panX, 0.001f)
        assertEquals(10f, out.panY, 0.001f)
    }

    // ---- Zoom lock gates the tap-and-hold zoom toggle ----

    @Test
    fun `toggle zoom with the lock on does not change the scale`() {
        // Zoomed in and locked: a resting hold must not zoom back out.
        val outZoomed = ZoomPan.toggleZoom(
            zoomed,
            posX = 500f, posY = 1000f, centerX = cx, centerY = cy,
            w = w, h = h, savedZoom = 2.5f, locked = true,
        )
        assertTransform(zoomed, outZoomed)

        // At 1x and locked: a resting hold must not zoom in either.
        val flat = ZoomPan.Transform(1f, 0f, 0f)
        val outFlat = ZoomPan.toggleZoom(
            flat,
            posX = 500f, posY = 1000f, centerX = cx, centerY = cy,
            w = w, h = h, savedZoom = 2.5f, locked = true,
        )
        assertTransform(flat, outFlat)
    }

    @Test
    fun `toggle zoom with the lock off zooms in and back out`() {
        val flat = ZoomPan.Transform(1f, 0f, 0f)
        val zoomedIn = ZoomPan.toggleZoom(
            flat,
            posX = cx, posY = cy, centerX = cx, centerY = cy,
            w = w, h = h, savedZoom = 2.5f, locked = false,
        )
        assertEquals(2.5f, zoomedIn.zoom, 0.001f)
        assertEquals(0f, zoomedIn.panX, 0.001f)
        assertEquals(0f, zoomedIn.panY, 0.001f)

        val backOut = ZoomPan.toggleZoom(
            zoomedIn,
            posX = cx, posY = cy, centerX = cx, centerY = cy,
            w = w, h = h, savedZoom = 2.5f, locked = false,
        )
        assertTransform(flat, backOut)
    }
}
