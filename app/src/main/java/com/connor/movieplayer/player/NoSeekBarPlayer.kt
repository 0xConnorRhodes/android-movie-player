package com.connor.movieplayer.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/**
 * Wraps the ExoPlayer so the persistent media notification hides its draggable
 * seek bar. The system renders that bar whenever COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM
 * is advertised (mapped to PlaybackState ACTION_SEEK_TO); withholding the command
 * removes the bar while leaving play/pause and the seek-back / forward buttons intact.
 *
 * In-app seeking still works: the UI seeks via [seekInCurrentItem], which uses the
 * two-argument [Player.seekTo] (COMMAND_SEEK_TO_MEDIA_ITEM) instead of the
 * single-argument form that COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM gates.
 */
class NoSeekBarPlayer(player: Player) : ForwardingPlayer(player) {
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands()
            .buildUpon()
            .remove(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            .build()
}

/**
 * Seek within the current media item. Uses the two-argument [Player.seekTo]
 * (COMMAND_SEEK_TO_MEDIA_ITEM) so it keeps working even though
 * COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM is withheld by [NoSeekBarPlayer].
 */
fun Player.seekInCurrentItem(positionMs: Long) {
    seekTo(currentMediaItemIndex, positionMs)
}
