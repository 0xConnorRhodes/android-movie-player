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
        PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_UP to PlayerAction.VOLUME_UP,
        PlayerGesture.DOUBLE_TAP_HOLD_SWIPE_DOWN to PlayerAction.VOLUME_DOWN,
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

    /** Double-tap, hold + vertical swipe: volume on the default pair
     * (brightness if the user binds the old brightness pair back). */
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
