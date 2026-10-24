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

    /** Focal vertical travel that live-commits a two-finger gesture as a
     * vertical swipe (vs. pinch). Deliberately smaller than a real swipe —
     * real swipes travel 200-700px — but big enough that the parallel drift
     * of an actual pinch doesn't misfire it. */
    const val TwoFingerSwipeSlopDp = 20

    /** Finger-span change that live-commits a two-finger gesture as a
     * pinch. Larger than the swipe slop on purpose: real two-finger swipes
     * drift the span by hundreds of px, and the swipe check must get first
     * crack at classifying them. */
    const val TwoFingerPinchSlopDp = 30

    /** Brightness change per discrete BRIGHTNESS_UP/DOWN gesture action. */
    const val BrightnessGestureStep = 0.125f
}
