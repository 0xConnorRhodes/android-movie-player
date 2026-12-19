package com.connor.movieplayer.ui

import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * The player's system-bar decision (hide for full-screen video, show
 * otherwise), split out of the player composable so the reapply points
 * are unit-testable.
 *
 * Why reapply: some devices (Alldocube tablet, 2026-12) re-show the
 * system bars behind the app when a task switch returns to it. A wiring
 * that only applies the decision when it CHANGES never re-hides them —
 * the status and navigation bars then stay visible until the user
 * toggles full screen off and on again. The fix is to re-apply the same
 * standing decision on every foreground regain (lifecycle ON_RESUME and
 * window focus gain) exactly as on every decision change, while the
 * decision itself keeps honoring the user's explicit toolbar choice:
 * a manual non-fullscreen stays shown, a manual full screen stays hidden.
 */
class SystemBars(
    private val hide: () -> Unit,
    private val show: () -> Unit,
) {
    /** True while the player wants the bars hidden (full screen, not PiP). */
    var wantHidden: Boolean = false
        private set

    /** Sets the decision and applies it. Call on every decision change. */
    fun decide(hidden: Boolean) {
        wantHidden = hidden
        apply()
    }

    /** Re-applies the standing decision. Idempotent; safe on every resume. */
    fun apply() = if (wantHidden) hide() else show()

    companion object {
        /** Behavior for a swipe-reveal while hidden (the player's existing one). */
        val SWIPE_BEHAVIOR: Int =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        /** The bars the player manages: status + navigation together. */
        val BARS: Int = WindowInsetsCompat.Type.systemBars()
    }
}
