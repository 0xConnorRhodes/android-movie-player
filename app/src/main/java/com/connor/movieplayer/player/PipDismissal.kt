package com.connor.movieplayer.player

/**
 * What happens to playback when the player activity stops.
 *
 * The activity only stops while still flagged as picture-in-picture in
 * two situations: the PiP window was dismissed (dragged to the X, or its
 * close button tapped — an expanded activity restarts and resumes
 * without stopping), and the screen going off while floating (the PiP
 * window returns after unlock). Connor wants a dismissal to hand off to
 * audio-only background playback (2026-12-03): the PlaybackService
 * player keeps running under its media notification, exactly like the
 * screen-off case already continues. So a stop while in PiP never stops
 * playback; on a lit screen (a real dismissal, not a screen-off) the
 * handoff first pushes the current position through the same
 * bookkeeping stop() used, then leaves the service player alone.
 */
object PipDismissal {
    enum class Action {
        /** Dismissed on a lit screen: push the position, keep playing in the background service. */
        CONTINUE_IN_BACKGROUND,

        /** Leave the player entirely alone. */
        NONE,
    }

    fun actionForActivityStop(inPictureInPicture: Boolean, screenInteractive: Boolean): Action =
        if (inPictureInPicture && screenInteractive) {
            Action.CONTINUE_IN_BACKGROUND
        } else {
            Action.NONE
        }
}
