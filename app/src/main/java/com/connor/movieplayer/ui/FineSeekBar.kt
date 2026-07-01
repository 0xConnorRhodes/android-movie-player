package com.connor.movieplayer.ui

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp

/**
 * A seek bar that supports "fine seeking": while dragging, the further the finger is held above
 * the bar, the smaller the timeline change per pixel of horizontal movement.
 *
 * - A tap (press + release without crossing touch slop) jumps to the tapped fraction.
 * - A drag adjusts from the value at press time, with sensitivity scaled by vertical height.
 */
@Composable
fun FineSeekBar(
    progress: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val trackColor = Color.White.copy(alpha = 0.3f)
    val progressState = rememberUpdatedState(progress)
    val onChangeState = rememberUpdatedState(onValueChange)
    val onFinishState = rememberUpdatedState(onValueChangeFinished)

    Box(
        modifier = modifier
            .height(SeekHitHeight)
            .pointerInput(Unit) {
                val widthPx = size.width.toFloat()
                val heightPx = size.height.toFloat()
                val slop = TouchSlop.toPx()
                val scaleHeight = ScaleHeight.toPx()
                val slopSq = slop * slop
                awaitPointerEventScope {
                    while (true) {
                        val down = awaitFirstDown()
                        val startX = down.position.x
                        val v0 = progressState.value
                        var moved = false
                        var value = v0
                        var lastX = startX
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.first()
                                if (change.changedToUp()) {
                                    change.consume()
                                    break
                                }
                                change.consume()
                                val x = change.position.x
                                val y = change.position.y
                                if (!moved) {
                                    val ddx = x - startX
                                    val ddy = y - down.position.y
                                    if (ddx * ddx + ddy * ddy >= slopSq) {
                                        moved = true
                                        lastX = x
                                    }
                                } else {
                                    val ddx = x - lastX
                                    val heightAbove = (heightPx / 2f - y).coerceAtLeast(0f)
                                    val effectiveWidth = widthPx * (1f + heightAbove / scaleHeight)
                                    value = (value + ddx / effectiveWidth).coerceIn(0f, 1f)
                                    onChangeState.value.invoke(value)
                                    lastX = x
                                }
                            }
                        } finally {
                            if (!moved) {
                                value = (startX / widthPx).coerceIn(0f, 1f)
                                onChangeState.value.invoke(value)
                            }
                            onFinishState.value.invoke(value)
                        }
                    }
                }
            }
            .drawBehind {
                val w = size.width
                val cy = size.height / 2f
                val track = TrackThickness.toPx()
                val thumb = ThumbRadius.toPx()
                val corner = CornerRadius(track / 2f, track / 2f)
                val activeEnd = progress * w
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, cy - track / 2f),
                    size = Size(w, track),
                    cornerRadius = corner
                )
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, cy - track / 2f),
                    size = Size(activeEnd.coerceAtLeast(0f), track),
                    cornerRadius = corner
                )
                drawCircle(
                    color = activeColor,
                    radius = thumb,
                    center = Offset(activeEnd, cy)
                )
            }
    )
}

private val SeekHitHeight = 32.dp
private val TouchSlop = 12.dp
private val ScaleHeight = 120.dp
private val TrackThickness = 4.dp
private val ThumbRadius = 7.dp
