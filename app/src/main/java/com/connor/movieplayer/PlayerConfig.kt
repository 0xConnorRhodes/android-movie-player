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
     * (whatever it is mapped to — toggle zoom by default) fires. 400ms, the
     * standard Android long-press timeout: the old 200ms fired from the lazy
     * first press of a slow double tap or the tap half of a tap-swipe,
     * zooming a zoomed video out mid-gesture (armed presses never arm the
     * long-press at all now, but a cold lazy press still needs a threshold
     * that only a deliberate hold can meet). The player shows a fingertip
     * glow filling over exactly this window, so the hold reads as a
     * countdown, and the ring flash at completion confirms the action.
     */
    const val ControlsLongPressMs = 400L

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

    /** Vertical travel (as a fraction of the view height) that commits the
     * armed two-finger swipe to live brightness tracking. A plain slop is
     * not enough: a two-finger TAP on a real screen drifts several mm
     * (~50-150px focal travel) — past a 20dp slop, so the old rule read
     * every drifted tap as a brightness slide. A deliberate brightness
     * drag sweeps hundreds of px; 20% of the view height sits far above
     * any tap drift and well inside every real swipe. Below the commit the
     * gesture applies no level change, and a lift without it fires
     * nothing (the pill still shows from the moment of arming). */
    const val TwoFingerSwipeCommitFraction = 0.2f

    /** How long two fingers must REST on the video (touch-slop-still)
     * before the two-finger swipe mode arms: a glow fills at each
     * fingertip over this window, then locks the gesture into swipe
     * mode (vertical drag = brightness, pinch suspended). Motion before
     * the hold completes classifies as pinch/pan instead — the swipe is
     * always HELD into, never moved into, so a sloppy swipe can never
     * misfire into a pinch mid-drag. Arming is not a level commitment:
     * the sweep only starts once real travel passes
     * TwoFingerSwipeSlopDp. But an armed lift is not a tap either: a
     * lift with no drag fires nothing, and only a momentary two-finger
     * tap (never armed) toggles play/pause. */
    const val TwoFingerHoldMs = 500L

    /** How long the second press of a double tap must REST on the video
     * (touch-slop-still) before the one-finger hold drag arms: a glow fills
     * at the fingertip over this window, then the armed ring flash locks the
     * gesture in (vertical drag = volume or brightness per the bound pair,
     * and the gesture owns the screen — no pan, scrub, tap-swipe, or zoom).
     * The preceding tap already rules out a plain long press (that arm slot
     * is skipped for second-of-double-tap touches). Doubled from 300ms
     * to 600ms (2026-11-12): at 300ms the speed tap-swipe false-armed
     * brightness too often — a swipe that starts moving slowly has
     * crossed little distance by 300ms, so the arm won the race. At
     * 600ms a real swipe has had time to reveal itself, and any motion
     * whose TOTAL travel from the down point passes touch slop before
     * the hold completes cancels the arming (see PlayerScreen's
     * arm-window slop check) and falls back to the tap-swipe / pan
     * behavior. The default binding of the armed drag is VOLUME (2026-12:
     * the old brightness binding kept claiming double-tap swipes — a
     * double-tap-then-swipe with a human-length rest armed brightness
     * and the swipe slid brightness instead of volume; as volume the arm
     * can win the race without the gesture ever misfiring). */
    const val DoubleTapHoldArmMs = 600L

    /** Brightness change per discrete BRIGHTNESS_UP/DOWN gesture action. */
    const val BrightnessGestureStep = 0.125f

    /** Lowest slider/gesture brightness value. The range below 0 is the
     * Screen-Filter territory: 0 = the screen's minimum backlight (a
     * screenBrightness override of 0f), and negative values keep the
     * override pinned at that floor while a black overlay composites the
     * window's light output down by (1 + value). So -100% = alpha 1 = a
     * fully black picture, and the mapping is continuous across the floor
     * (overlay alpha starts at 0 exactly where the override bottoms out).
     * See the dim overlay in PlayerScreen. */
    const val BrightnessMinValue = -1f

    /** How long after a tap's lift a following swipe still counts as the
     * swipe half of a tap-swipe. Generous vs. the double-tap timeout so a
     * slightly lazy tap-swipe works even after the single-tap action has
     * already fired. */
    const val TapSwipeWindowMs = 400L

    /** Vertical travel that commits a tap-swipe as a volume swipe (and its
     * dominance over horizontal travel). Larger than touch-slop so the
     * jitter of a sloppy double-tap's second press doesn't arm it. */
    const val TapSwipeSlopDp = 24

    /** Speed change per discrete SPEED_UP/DOWN gesture action. */
    const val SpeedGestureStep = 0.25f

    /** Playback speed range. The OSD slider and the tap-swipe speed gesture
     * both sweep this span (a full screen width of horizontal travel
     * crosses the whole range). */
    const val MinPlaybackSpeed = 1f
    const val MaxPlaybackSpeed = 2f

    /** Playback-speed quantization denominator for the live tap-swipe
     * speed gesture: the drag quantizes to range/20 = 0.05 x steps — the
     * same granularity as the OSD speed slider (19 steps) — so the pill
     * always shows exactly the speed that is applied. Two constraints
     * drove the value up from a naive 0.01 x: each playbackParameters
     * write re-rates the audio time-stretch pipeline, and measured on the
     * wav-capture AVD (scripts/android-e2e/movie_player/speed-adjust-
     * matrix.sh + crackle_metric.py), SUSTAINED 0.01x-step writes pop the
     * audio roughly once per write (3-6 pops/s during slow drags, 15-16
     * pops/s bursts), while writes carrying >=0.05x steps pop far less
     * often and discrete 0.1x jumps and the OSD slider (0.05x steps) read
     * clean. Integer math (index*denom) so the endpoints land on exactly
     * 1f and 2f. */
    const val SpeedSwipeQuantumDenom = 20

    /** Min interval between playbackParameters writes while the live
     * speed swipe is tracking. Each write reconfigures ExoPlayer's audio
     * time-stretch pipeline; the wav-capture AVD measures roughly one
     * audible pop per write when writes land 50-500ms apart (see
     * $home_repo/apps/android/learnings/speed-swipe-playbackparameters-churn-crackle.md). 150ms keeps the audio tracking the pill within
     * ~0.15s while capping the write rate at ~7/s; the pending value
     * flushes at lift so the final speed always lands immediately. */
    const val SpeedApplyMinIntervalMs = 150L

    /** Smallest-screen-width (dp) at or above which a device counts as
     * "wide" for the tap-swipe speed gesture (unfolded foldables,
     * tablets). Foldables: ~443dp on the cover display (full-width
     * sweep), ~790dp unfolded (half-width sweep) — 600dp sits between
     * them and matches the standard window-size breakpoint. */
    const val SpeedSwipeWideMinSmallestWidthDp = 600

    /** Smallest-screen-width (dp) at or above which the OSD puts transport
     * (Back 30s / play / Forward 30s) and chrome (history, lock, brightness,
     * speed, preamp, clip, pip, the Ask agent button — plus the full-screen
     * toggle, which on narrower screens rides with the transport row
     * instead: the chrome row has no spare width there and one more 48dp
     * button pushed the pip button off 411dp phones) on ONE shared bottom
     * bar instead of two stacked rows. The stacked rows exist because one
     * line can't hold both groups (the pip button used to sit on top of
     * Back 30s).
     *
     * The bar is only shared where the whole row truly fits. The full
     * single line — every chrome control, both text pills at their widest
     * label, and the fixed transport — needs ~690dp at font scale 1.3
     * (exactly the width where the v132 padding trims made it fit on the
     * foldable inner display). Below that the row overflows, the
     * scroller arms, the trailing controls sit off-screen behind the fixed
     * transport, and the preamp pill clips mid-label at the viewport edge:
     * a 600dp-class tablet could not show the Ask agent button at all.
     * So the single bar starts at 690dp; small tablets take the stacked
     * rows in both orientations, where every control is visible and one
     * tap away with no scrolling. */
    const val OsdSingleRowMinSmallestWidthDp = 690

    /**
     * How much the chrome row's content may exceed the row's width before
     * the row becomes horizontally scrollable. Below this, the row lays out
     * as a plain Row. A horizontalScroll with no travel is not harmless:
     * its drag detector still claims every touch that drifts horizontally
     * past touch slop, silently cancelling the click of whatever control
     * the finger was on (v132 bug: a thumb-roll tap on the preamp pill,
     * clip and PiP controls did nothing while the row could not even move
     * to show why). Controls are 48dp icon buttons and ~40-55dp pills, so
     * up to this much overflow only eats the trailing control's invisible
     * touch padding — glyphs start 10-12dp inside their boxes. Real
     * overflow (bigger font scales, narrower windows) still gets a
     * scrollable row; there the trade is honest because the row visibly
     * scrolls. */
    const val ChromeOverflowToleranceDp = 12

    /** Largest smallest-screen-width (dp) that still counts as the FOLDED
     * cover display for the full-screen rule: at or below this width, a
     * foldable held in portrait shows the system bars (the one-swipe path
     * home) instead of immersive video. Foldables: ~443dp on the
     * cover display, ~852dp unfolded — the same breakpoint as
     * [OsdSingleRowMinSmallestWidthDp] (600dp sits between them and matches
     * the standard window-size breakpoint). Only consulted when the device
     * actually has a folding feature, so ordinary phones (narrow in both
     * orientations) keep immersive video in portrait too. */
    const val FoldedCoverMaxSmallestWidthDp = 600

    /** Fraction of the window width that sweeps the whole speed range on
     * a wide screen. The inner display of an unfolded foldable is ~2x the
     * width of the cover screen, so a full-width sweep there would need a
     * thumb-numbing drag — halve it instead. */
    const val SpeedSwipeWideSweepFraction = 0.5f

    /**
     * While the on-screen controls are visible, a single-finger horizontal
     * slide scrubs the video at this many seconds per centimeter of finger
     * travel (MX Player's default `drag_seek_speed`). It does not scale with
     * the length of the file, so a long movie stays finely adjustable. The
     * slide owns the gesture: it does not also pan a zoomed picture, and a
     * two-finger gesture (brightness) cancels it. Controls hidden: horizontal
     * movement pans when zoomed and never seeks.
     */
    const val ControlsSeekSecPerCm = 10f

    /** Minimum gap between player seeks while a controls-visible slide is
     * tracking, so a 120Hz drag doesn't seek every frame. A jump of at
     * least [ControlsSeekMinDeltaMs] seeks immediately anyway. */
    const val ControlsSeekMinIntervalMs = 50L

    /** Media-time change that forces a seek during a slide even inside
     * [ControlsSeekMinIntervalMs], so a fast flick still moves the frame. */
    const val ControlsSeekMinDeltaMs = 400L
}
