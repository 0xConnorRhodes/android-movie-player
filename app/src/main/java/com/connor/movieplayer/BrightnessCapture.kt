package com.connor.movieplayer

/**
 * The starting value for an armed brightness swipe.
 *
 * Arming a brightness gesture must never change the brightness. The
 * slider starts at the effective current brightness and moves from
 * there only when the user swipes. The effective current brightness
 * is the value the app itself has set when it has set one (that value
 * is what the window override currently shows, including the negative
 * overlay range below the screen minimum). Otherwise the route
 * depends on the system brightness mode:
 *
 * Manual mode: the stored system setting is the level in effect, so
 * it is scaled from its 0..255 range into the slider's 0..1 range.
 *
 * Automatic (adaptive) mode: the stored system int is only the last
 * manual level — ambient adjustments never write it, and no API
 * exposes the level actually applied — so the stored int is never
 * read here. The capture starts from the last brightness the user
 * set inside the app (persisted across sessions), which is the best
 * available stand-in: it may not match the screen's current effective
 * level, but it is far closer than a possibly ancient manual anchor.
 *
 * The capture is a pure read. It writes no brightness value anywhere:
 * not to the window attributes and not to the system setting. The
 * caller reads the system state fresh at arm time and passes the
 * values in.
 */
object BrightnessCapture {

    /**
     * [appSetValue] is the brightness the app has set this session, or
     * null when the app has set none and the window follows the
     * system. [rememberedBrightness] is the last brightness the user
     * set inside the app, persisted across sessions, or null when the
     * user has set none yet. [storedBrightness] is the raw stored
     * system setting in 0..255, or null when the read failed; it is
     * consulted only in manual mode. [automaticMode] is true when the
     * system brightness mode is SCREEN_BRIGHTNESS_MODE_AUTOMATIC.
     * [fallback] is the caller's current slider state, used when no
     * source applies: the capture never invents a level of its own.
     */
    fun startValue(
        appSetValue: Float?,
        rememberedBrightness: Float?,
        storedBrightness: Int?,
        automaticMode: Boolean,
        fallback: Float,
    ): Float {
        if (appSetValue != null) return appSetValue
        if (automaticMode) {
            return rememberedBrightness ?: fallback
        }
        if (storedBrightness != null) {
            return (storedBrightness / 255f).coerceIn(0f, 1f)
        }
        return fallback
    }
}
