package com.connor.movieplayer

/**
 * The starting value for an armed brightness swipe.
 *
 * Arming a brightness gesture must never change the brightness. The
 * slider starts at the effective current brightness and moves from
 * there only when the user swipes. The effective current brightness
 * is the value the app itself has set when it has set one (that value
 * is what the window override currently shows, including the negative
 * overlay range below the screen minimum). Otherwise it is the
 * device's current screen brightness from the system setting, scaled
 * from its 0..255 range into the slider's 0..1 range.
 *
 * The capture is a pure read. It writes no brightness value anywhere:
 * not to the window attributes and not to the system setting. The
 * caller reads the system setting fresh at arm time and passes the
 * raw value in, so a level the system or the user changed after the
 * player opened is the level the slider starts from.
 */
object BrightnessCapture {

    /**
     * [appSetValue] is the brightness the app has set this session, or
     * null when the app has set none and the window follows the
     * system. [systemBrightness] is the raw system setting in 0..255,
     * or null when the read failed. [fallback] is the caller's current
     * slider state, used only when neither source is available: the
     * capture never invents a level of its own.
     */
    fun startValue(
        appSetValue: Float?,
        systemBrightness: Int?,
        fallback: Float,
    ): Float {
        if (appSetValue != null) return appSetValue
        if (systemBrightness != null) {
            return (systemBrightness / 255f).coerceIn(0f, 1f)
        }
        return fallback
    }
}
