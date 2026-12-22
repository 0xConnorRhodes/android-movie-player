package com.connor.movieplayer

/**
 * Tap-style inputs recognized on the player's video surface. Each gesture
 * maps to exactly one [PlayerAction] (or [PlayerAction.NONE]); several
 * gestures may share the same action (by default, double tap and
 * two-finger tap both toggle play/pause). The map is user-configurable in
 * Settings and persisted by
 * [com.connor.movieplayer.data.SettingsStore].
 */
enum class PlayerGesture(val label: String) {
    SINGLE_TAP("Single tap"),
    DOUBLE_TAP("Double tap"),
    LONG_PRESS("Long press"),
    TWO_FINGER_TAP("Two-finger tap"),
    TWO_FINGER_SWIPE_UP("Two-finger hold + swipe up"),
    TWO_FINGER_SWIPE_DOWN("Two-finger hold + swipe down"),
    DOUBLE_TAP_HOLD_SWIPE_UP("Double-tap, hold + swipe up"),
    DOUBLE_TAP_HOLD_SWIPE_DOWN("Double-tap, hold + swipe down"),
    TAP_SWIPE_UP("Tap, then swipe up"),
    TAP_SWIPE_DOWN("Tap, then swipe down"),
    TAP_SWIPE_LEFT("Tap, then swipe left"),
    TAP_SWIPE_RIGHT("Tap, then swipe right"),
}

/** Player functions a gesture can trigger. */
enum class PlayerAction(val label: String) {
    NONE("None"),
    TOGGLE_CONTROLS("Show / hide controls"),
    TOGGLE_ZOOM("Toggle zoom"),
    TOGGLE_PLAY_PAUSE("Play / pause"),
    SEEK_BACK("Seek back 30s"),
    SEEK_FORWARD("Seek forward 30s"),
    BRIGHTNESS_UP("Brightness up"),
    BRIGHTNESS_DOWN("Brightness down"),
    VOLUME_UP("Volume up"),
    VOLUME_DOWN("Volume down"),
    SPEED_UP("Speed up"),
    SPEED_DOWN("Speed down"),
}

/** The gesture map a fresh install ships with. */
object GestureDefaults {
    val MAP: Map<PlayerGesture, PlayerAction> = mapOf(
        PlayerGesture.SINGLE_TAP to PlayerAction.TOGGLE_CONTROLS,
        PlayerGesture.LONG_PRESS to PlayerAction.TOGGLE_ZOOM,
        PlayerGesture.DOUBLE_TAP to PlayerAction.TOGGLE_PLAY_PAUSE,
        PlayerGesture.TWO_FINGER_TAP to PlayerAction.TOGGLE_PLAY_PAUSE,
        PlayerGesture.TWO_FINGER_SWIPE_UP to PlayerAction.BRIGHTNESS_UP,
        PlayerGesture.TWO_FINGER_SWIPE_DOWN to PlayerAction.BRIGHTNESS_DOWN,
        PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP to PlayerAction.BRIGHTNESS_UP,
        PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN to PlayerAction.BRIGHTNESS_DOWN,
        PlayerGesture.TAP_SWIPE_UP to PlayerAction.VOLUME_UP,
        PlayerGesture.TAP_SWIPE_DOWN to PlayerAction.VOLUME_DOWN,
        PlayerGesture.TAP_SWIPE_RIGHT to PlayerAction.SPEED_UP,
        PlayerGesture.TAP_SWIPE_LEFT to PlayerAction.SPEED_DOWN,
    )
}

/**
 * Live (continuous) tracking a hold-swipe runs while the finger is down.
 * A pair of directions bound to matching up/down steps tracks that level
 * continuously; anything else stays discrete (one step fires on lift).
 */
enum class SwipeLiveMode { NONE, BRIGHTNESS, VOLUME }

/** Which live modes the gesture map enables, resolved once per gesture. */
object GestureLiveModes {
    /** Two-finger hold + vertical swipe: brightness on the default pair. */
    fun twoFingerSwipe(map: Map<PlayerGesture, PlayerAction>): SwipeLiveMode =
        if (map[PlayerGesture.TWO_FINGER_SWIPE_UP] == PlayerAction.BRIGHTNESS_UP &&
            map[PlayerGesture.TWO_FINGER_SWIPE_DOWN] == PlayerAction.BRIGHTNESS_DOWN
        ) SwipeLiveMode.BRIGHTNESS else SwipeLiveMode.NONE

    /** Double-tap, hold + vertical swipe: brightness on the default pair
     * (volume if the user binds the volume pair). */
    fun doubleTapHold(map: Map<PlayerGesture, PlayerAction>): SwipeLiveMode =
        when {
            map[PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP] == PlayerAction.BRIGHTNESS_UP &&
                map[PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN] == PlayerAction.BRIGHTNESS_DOWN ->
                SwipeLiveMode.BRIGHTNESS
            map[PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP] == PlayerAction.VOLUME_UP &&
                map[PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN] == PlayerAction.VOLUME_DOWN ->
                SwipeLiveMode.VOLUME
            else -> SwipeLiveMode.NONE
        }

    /** Tap, then vertical swipe: volume on the default pair. */
    fun tapSwipe(map: Map<PlayerGesture, PlayerAction>): SwipeLiveMode =
        if (map[PlayerGesture.TAP_SWIPE_UP] == PlayerAction.VOLUME_UP &&
            map[PlayerGesture.TAP_SWIPE_DOWN] == PlayerAction.VOLUME_DOWN
        ) SwipeLiveMode.VOLUME else SwipeLiveMode.NONE

    /** Tap, then horizontal swipe: speed on the default pair. */
    fun tapSwipeSpeed(map: Map<PlayerGesture, PlayerAction>): Boolean =
        map[PlayerGesture.TAP_SWIPE_RIGHT] == PlayerAction.SPEED_UP &&
            map[PlayerGesture.TAP_SWIPE_LEFT] == PlayerAction.SPEED_DOWN
}

/**
 * The zoom/pan transform of the video surface, as pure functions so the
 * gesture rules can be unit-tested without a screen. PlayerScreen holds
 * the live values and delegates every change to these functions; there
 * is no other path that writes zoom or pan.
 *
 * Zoom lock (the toolbar frame-and-lock button) freezes the transform:
 * while it is on, [pinch], [pan], and [toggleZoom] all return the
 * current transform unchanged, so the scale and offset stay exactly as
 * they were when the lock was pressed. A tap-swipe is an adjustment
 * gesture (volume or speed), never a pan: [pan] also returns the
 * current transform unchanged whenever the gesture is a tap-swipe,
 * whether the lock is on or off and whether the picture is zoomed or
 * not. A plain drag (no tap before it) is the only single-finger pan.
 */
object ZoomPan {

    /** One zoom/pan state: scale plus translation in pixels. */
    data class Transform(val zoom: Float, val panX: Float, val panY: Float)

    /**
     * A pinch step: [scaleFactor] is the finger-span ratio since the
     * previous frame, and the focal point moves from ([prevFocalX],
     * [prevFocalY]) to ([focalX], [focalY]). Keeps the content under
     * the focal point fixed while the scale changes, and follows the
     * focal point as it moves. Returns [current] unchanged while the
     * zoom lock is on.
     */
    fun pinch(
        current: Transform,
        scaleFactor: Float,
        focalX: Float,
        focalY: Float,
        prevFocalX: Float,
        prevFocalY: Float,
        centerX: Float,
        centerY: Float,
        w: Float,
        h: Float,
        locked: Boolean,
    ): Transform {
        if (locked) return current
        val target = (current.zoom * scaleFactor).coerceIn(1f, PlayerConfig.MaxZoom)
        if (target <= 1f) return Transform(1f, 0f, 0f)
        // Focal-point zoom: keep the content under the pinch midpoint
        // fixed while the zoom changes, and follow the midpoint as it
        // moves (two-finger drag). Derived by solving for T' that
        // keeps the world point under prevFocal pinned to focal:
        //   T' = focal - C - (Z'/Z)*(prevFocal - C - T)
        val ratio = target / current.zoom
        val newPanX = focalX - centerX - ratio * (prevFocalX - centerX - current.panX)
        val newPanY = focalY - centerY - ratio * (prevFocalY - centerY - current.panY)
        // With a center pivot, translation can wander at most
        // (zoom-1)*size/2 before edges show.
        val maxX = (target - 1f) * w / 2f
        val maxY = (target - 1f) * h / 2f
        return Transform(
            target,
            newPanX.coerceIn(-maxX, maxX),
            newPanY.coerceIn(-maxY, maxY),
        )
    }

    /**
     * A pan step of ([dx], [dy]) pixels. Returns [current] unchanged
     * while the zoom lock is on, whenever the gesture is a tap-swipe
     * ([tapSwipe] — an adjustment gesture, never a pan), and at 1x
     * (nothing is off-screen to move). Otherwise the offset moves,
     * clamped so the picture's edges never pass the screen's edges.
     */
    fun pan(
        current: Transform,
        dx: Float,
        dy: Float,
        w: Float,
        h: Float,
        locked: Boolean,
        tapSwipe: Boolean,
    ): Transform {
        if (locked || tapSwipe) return current
        if (current.zoom <= 1f) return current
        val maxX = (current.zoom - 1f) * w / 2f
        val maxY = (current.zoom - 1f) * h / 2f
        return Transform(
            current.zoom,
            (current.panX + dx).coerceIn(-maxX, maxX),
            (current.panY + dy).coerceIn(-maxY, maxY),
        )
    }

    /**
     * The toggle-zoom action (tap-and-hold by default): out to 1x, or
     * in to [savedZoom] centered on the triggering position ([posX],
     * [posY]). Returns [current] unchanged while the zoom lock is on,
     * so a resting finger held on the screen for a better grip cannot
     * toggle the zoom out from under the lock.
     */
    fun toggleZoom(
        current: Transform,
        posX: Float,
        posY: Float,
        centerX: Float,
        centerY: Float,
        w: Float,
        h: Float,
        savedZoom: Float,
        locked: Boolean,
    ): Transform {
        if (locked) return current
        if (current.zoom > 1f) return Transform(1f, 0f, 0f)
        val target = savedZoom.coerceIn(1.01f, PlayerConfig.MaxZoom)
        // Center the saved zoom on the tap point (same closed form as
        // focal-point pinch, from Z=1/T=0):  T = (tap - C) * (1 - Z').
        val maxX = (target - 1f) * w / 2f
        val maxY = (target - 1f) * h / 2f
        return Transform(
            target,
            ((posX - centerX) * (1f - target)).coerceIn(-maxX, maxX),
            ((posY - centerY) * (1f - target)).coerceIn(-maxY, maxY),
        )
    }
}

/**
 * Which presses arm the hold-to-brightness gesture. The single-finger
 * arm belongs to the held second press of a tap chain (tap, then press
 * and hold): a plain press and hold with no tap before it never arms
 * it. The two-finger tap and hold arms on its own press, as before.
 */
object HoldArmPolicy {
    /** True when a one-finger press may arm the brightness hold. */
    fun singleFingerArms(completedTapsBeforePress: Int): Boolean =
        completedTapsBeforePress >= 1

    /**
     * True when the single-finger long press (the zoom toggle) must not
     * run for this press: any press inside a tap chain is spoken for by
     * the chain, so the held second press arms brightness without also
     * firing the zoom toggle at the shorter long-press gate.
     */
    fun longPressSuppressed(completedTapsBeforePress: Int): Boolean =
        completedTapsBeforePress > 0

    /** True when a press with this many fingers may arm a hold. */
    fun fingersArm(pointerCount: Int): Boolean = pointerCount >= 2
}

/**
 * The one shared brightness hold duration: how long a tap-and-hold
 * must rest on the video before the brightness slider arms. Both
 * arming gestures use it, the two-finger tap-and-hold and the
 * single-finger tap then tap-and-hold again, so the two paths can
 * never drift apart again (they once held separate hard-coded
 * values, 500 ms and 600 ms; the single shared default is 500 ms,
 * the old two-finger value, chosen 2026-12-22).
 *
 * The value is a user setting (SettingsStore.brightnessHoldMs),
 * persisted and carried by settings import/export. The accepted
 * range is [MIN_MS]..[MAX_MS]: below 100 ms a hold is too close to
 * a tap to be a deliberate hold, and above 2000 ms a hold reads as
 * the app not responding. Out-of-range values are clamped, the
 * same way the neighboring numeric settings clamp (the preamp gain
 * into its dB range, the skip-silence tuning into its seconds
 * ranges).
 */
object BrightnessHold {
    const val DEFAULT_MS = 500L
    const val MIN_MS = 100L
    const val MAX_MS = 2000L

    fun coerced(ms: Long): Long = ms.coerceIn(MIN_MS, MAX_MS)

    /** The duration the two-finger tap-and-hold arms on. */
    fun twoFingerArmMs(configuredMs: Long): Long = coerced(configuredMs)

    /** The duration the single-finger tap then tap-and-hold arms on. */
    fun singleFingerArmMs(configuredMs: Long): Long = coerced(configuredMs)
}

/**
 * When the hold glow animation may play. Visual only: this policy
 * decides whether the glow is shown, never whether a hold arms or
 * fires. A single tap and hold on its own shows no glow, even though
 * its long-press gate still runs and fires as before. The glow plays
 * only once the held second press of a single-finger tap chain is
 * down. The two-finger tap and hold keeps its glow.
 */
object HoldGlowPolicy {
    /** True when the hold glow may play for a press. */
    fun plays(completedTapsBeforePress: Int, pointerCount: Int): Boolean =
        pointerCount >= 2 || completedTapsBeforePress >= 1
}
