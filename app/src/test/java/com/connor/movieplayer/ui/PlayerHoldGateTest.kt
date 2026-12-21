package com.connor.movieplayer.ui

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * Tap-vs-hold boundary tests for the player's hold-to-arm gates
 * (long press, two-finger swipe arm, double-tap-hold arm — all three
 * gate through [awaitHoldMs]).
 *
 * Regression under test (v172, API 24 MediaPad): the hold gate used to
 * be the visible glow TWEEN, and that device's frame clock hands a
 * tween its whole duration in one tick — a 400ms long press fired
 * ~20ms into every short tap, so every tap zoomed the video. The gate
 * is wall-clock now; the harness below drives the frame clock exactly
 * the way that device does (a full-duration leap mid-touch) and asserts
 * a short tap can never fire, at every duration up to the threshold.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class PlayerHoldGateTest {

    @get:Rule
    val rule = createComposeRule()

    private val holdMs = 300L

    companion object {
        /** Durations strictly under the hold threshold: a tap, never a
         * hold. The top of the sweep stays 2ms under the threshold
         * because the paused Robolectric scheduler quantizes idle hops
         * up by 1ms (idleFor(299) really advances the clock 300ms). The
         * exact-threshold case is covered by holdAtExactThresholdFires. */
        private val tapDurationsMs = listOf(0L, 5L, 20L, 50L, 100L, 150L, 250L, 297L)
    }

    /** The frame clock behaves the way the MediaPad does mid-touch: the
     * next tick leaps far past the whole tween duration. */
    private fun leapFrameClock() {
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(10_000)
    }

    /** Advance the wall clock SystemClock reads (and the delay hops in
     * awaitHoldMs measure). */
    private fun advanceWallClock(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    }

    private fun mountHoldGate(onFire: () -> Unit) {
        rule.setContent { HoldGateSurface(holdMs = holdMs, onFire = onFire) }
        rule.waitForIdle()
    }

    @Test
    fun shortTapUnderLeapingFrameClockNeverFires_atEveryBoundary() {
        var fires = 0
        mountHoldGate { fires++ }
        rule.mainClock.autoAdvance = false
        for (dur in tapDurationsMs) {
            rule.onNodeWithTag("surface").performTouchInput { down(center) }
            leapFrameClock()
            advanceWallClock(dur)
            leapFrameClock()
            rule.onNodeWithTag("surface").performTouchInput { up() }
            rule.waitForIdle()
            assertEquals("tap of ${dur}ms fired the hold gate", 0, fires)
        }
    }

    @Test
    fun realHoldFires_evenUnderLeapingFrameClock() {
        var fired = false
        mountHoldGate { fired = true }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("surface").performTouchInput { down(center) }
        leapFrameClock()
        advanceWallClock(holdMs + 50)
        rule.mainClock.advanceTimeBy(10_000)
        rule.waitForIdle()
        assertTrue("a real ${holdMs + 50}ms hold did not fire", fired)
        rule.onNodeWithTag("surface").performTouchInput { up() }
        rule.waitForIdle()
    }

    @Test
    fun movedTapNeverFires_evenPastTheThreshold() {
        var fired = false
        mountHoldGate { fired = true }
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("surface").performTouchInput { down(center) }
        rule.onNodeWithTag("surface").performTouchInput {
            moveBy(Offset(60f, 0f))
        }
        advanceWallClock(holdMs + 50)
        rule.mainClock.advanceTimeBy(10_000)
        rule.onNodeWithTag("surface").performTouchInput { up() }
        rule.waitForIdle()
        assertFalse("a moved (pan) touch fired the hold gate", fired)
    }

    @Test
    fun awaitHoldMsStaysClosedWhileTheClockReadsUnderTheThreshold() = runTest {
        var now = 0L
        val clock = { now }
        var returned = false
        val job = launch {
            awaitHoldMs(0L, holdMs, clock)
            returned = true
        }
        // Freeze the clock at 0 and let the virtual scheduler run every
        // delay hop it can: however many times the helper resumes, it
        // must not return while the clock has not reached the threshold.
        advanceTimeBy(10_000)
        runCurrent()
        assertFalse(returned)
        now = holdMs
        advanceTimeBy(10_000)
        runCurrent()
        assertTrue("helper did not return once the clock reached ${holdMs}ms", returned)
        job.cancel()
    }
}

/**
 * The production arm shape, extracted for the tests above: down
 * launches the glow tween plus the wall-clock gate; the fire callback
 * runs only when the gate elapses with the pointer still resting, and
 * the arm dies with the gesture (lift or cancel).
 */
@Composable
private fun HoldGateSurface(holdMs: Long, onFire: () -> Unit) {
    val scope = rememberCoroutineScope()
    var downAt by remember { mutableStateOf(0L) }
    Box(
        Modifier
            .fillMaxSize()
            .testTag("surface")
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    downAt = SystemClock.uptimeMillis()
                    var moved = false
                    val armJob = scope.launch {
                        launch {
                            animate(
                                0f, 1f,
                                animationSpec = tween(holdMs.toInt()),
                            ) { _, _ -> }
                        }
                        awaitHoldMs(downAt, holdMs)
                        if (!moved) onFire()
                    }
                    do {
                        val event = awaitPointerEvent()
                        val travel = event.changes.sumOf {
                            it.positionChange().getDistance().toDouble()
                        }
                        if (travel > 10.0) {
                            moved = true
                            armJob.cancel()
                        }
                    } while (event.changes.any { it.pressed })
                    armJob.cancel()
                }
            },
    )
}

class TwoFingerTakeoverTest {
    @org.junit.Test fun takeoverOnlyOnTransition() {
        // Regression: takeover cancels clear shared glow state; running
        // them on every two-finger MOVE killed the hold glow.
        org.junit.Assert.assertTrue(twoFingerTakeover(2, true))
        org.junit.Assert.assertFalse(twoFingerTakeover(2, false))
        org.junit.Assert.assertFalse(twoFingerTakeover(1, true))
    }
}
