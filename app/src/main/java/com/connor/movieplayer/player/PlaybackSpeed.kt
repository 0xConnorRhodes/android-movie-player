package com.connor.movieplayer.player

/**
 * Playback speed is a session setting: once a speed is playing in this
 * session it carries to every later item, however the item was reached
 * (autoplay advance, manual next, playlist tap). A per-file saved speed
 * only seeds the FIRST item of a session (cold start / fresh open), so
 * the speed the UI shows and the speed the player applies can never
 * diverge on an item change the way they did when play() re-applied
 * each new file's own saved speed (an unplayed file's default 1x).
 */
object PlaybackSpeed {
    /** Speed to apply when a new item becomes active. */
    fun forNewItem(sessionSpeed: Float?, savedSpeed: Float): Float =
        sessionSpeed ?: savedSpeed
}
