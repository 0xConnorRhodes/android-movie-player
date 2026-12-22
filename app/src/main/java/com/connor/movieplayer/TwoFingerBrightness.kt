package com.connor.movieplayer

/**
 * Brightness mapping for the armed two-finger hold swipe.
 *
 * The mapping starts at the position where the hold armed. There is no
 * travel threshold: the first movement after arming changes the level.
 * The focal position is the mean of the two fingers, so moving only one
 * finger while the other stays still moves the focal position and
 * changes the level. A full view height of focal travel sweeps the
 * whole range. Moving up brightens and moving down dims.
 */
object TwoFingerBrightness {
    fun brightness(
        startBrightness: Float,
        armFocalY: Float,
        fingerAY: Float,
        fingerBY: Float,
        height: Float,
    ): Float {
        if (height <= 0f) return startBrightness
        val focalY = (fingerAY + fingerBY) / 2f
        return (startBrightness - (focalY - armFocalY) / height)
            .coerceIn(PlayerConfig.BrightnessMinValue, 1f)
    }
}
