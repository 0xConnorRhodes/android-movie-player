package com.connor.movieplayer

/**
 * Compile-time player tunables. Edit a value here and rebuild the APK
 * (`scripts/bin/android-release`) — every field is a `const`, so the
 * compiler inlines it into the bytecode. There is no TOML-to-source
 * pipeline in Android; a Kotlin object is the native equivalent.
 */
object PlayerConfig {
    /**
     * How long to press and hold on the video before the long-press action
     * (whatever it is mapped to — toggle zoom by default) fires.
     * Android's default long-press timeout is ~500ms.
     */
    const val ControlsLongPressMs = 200L

    /**
     * Fraction of screen height at the top AND bottom that does not pan
     * a zoomed video, so a swipe to show notifications (top) or the
     * nav bar (bottom) doesn't also drag the picture.
     */
    const val PanDeadZoneFraction = 0.05f

    /** Auto-hide delay for on-screen controls while playing. */
    const val ControlsAutoHideMs = 3000L

    /** Hold-to-unlock duration when the player is locked. */
    const val UnlockHoldMs = 600

    const val MaxZoom = 6f
    const val MinFlingSpeed = 50f

    /** Default zoom-in level for the toggle-zoom action. */
    const val DefaultZoomTarget = 2.5f

    /** Max distance between two taps of a double tap (matches Android's
     * ViewConfiguration double-tap slop, which Compose does not expose). */
    const val DoubleTapSlopDp = 100

    /** Minimum vertical two-finger travel before a gesture counts as a
     * two-finger swipe (vs. pinch/pan noise). */
    const val TwoFingerSwipeMinDp = 48

    /** Brightness change per discrete BRIGHTNESS_UP/DOWN gesture action. */
    const val BrightnessGestureStep = 0.125f
}
