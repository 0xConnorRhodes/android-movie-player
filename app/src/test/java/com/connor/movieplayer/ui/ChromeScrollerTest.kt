package com.connor.movieplayer.ui

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.PlayerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * ChromeScroller arms the chrome row's horizontal drag detector ONLY when
 * the controls truly overflow the row (by more than
 * PlayerConfig.ChromeOverflowToleranceDp). A scroller with no travel is
 * the v132 dead-buttons bug: it claims every horizontally-drifted touch
 * on the pills and silently cancels the click while the row sits still.
 *
 * These tests assert the behavior contract through actual gestures: with
 * fitting or sub-tolerance content a horizontal drag must NOT move the
 * row (no drag detector armed, so a drifted tap stays a tap); with real
 * overflow the same drag must scroll and reach the clipped end.
 */
// A bare Application: ChromeScroller is pure Compose — no app graph needed.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class ChromeScrollerTest {

    @get:Rule
    val rule = createComposeRule()

    private var state: ScrollState? = null
    private var contentX = -1

    private fun setContent(viewportDp: Int, contentDp: Int) {
        rule.setContent {
            val s = rememberScrollState()
            state = s
            Box(Modifier.width(viewportDp.dp)) {
                ChromeScroller(
                    modifier = Modifier.fillMaxWidth(),
                    state = s,
                ) {
                    Box(
                        Modifier
                            .width(contentDp.dp)
                            .height(40.dp)
                            .background(Color.Red)
                            .onGloballyPositioned { contentX = it.positionInRoot().x.toInt() }
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun dragHorizontally() {
        rule.onRoot().performTouchInput { swipeLeft(durationMillis = 200) }
        rule.waitForIdle()
    }

    @Test
    fun fittingContent_dragDoesNotScroll() {
        setContent(viewportDp = 300, contentDp = 280)
        val before = contentX
        dragHorizontally()
        assertEquals("no scroller may arm over fitting content", before, contentX)
        assertEquals(0, state!!.value)
    }

    @Test
    fun subToleranceOverflow_dragDoesNotScroll() {
        // Overflow by less than the tolerance: the scroller must stay off
        // (this band only eats the trailing control's touch padding).
        val over = (PlayerConfig.ChromeOverflowToleranceDp - 4).coerceAtLeast(1)
        setContent(viewportDp = 300, contentDp = 300 + over)
        val before = contentX
        dragHorizontally()
        assertEquals("scroller must stay off below tolerance", before, contentX)
        assertEquals(0, state!!.value)
    }

    @Test
    fun realOverflow_dragScrollsToTheClippedEnd() {
        val over = PlayerConfig.ChromeOverflowToleranceDp + 8
        setContent(viewportDp = 300, contentDp = 300 + over)
        assertTrue(state!!.maxValue > 0)
        dragHorizontally()
        assertTrue(
            "drag must scroll real overflow (value=${state!!.value})",
            state!!.value > 0,
        )
        // Content reports its TRUE unbounded width: overflow is measured
        // against what the controls actually need, not the clamped row.
        assertTrue(contentX <= 0)
    }
}
