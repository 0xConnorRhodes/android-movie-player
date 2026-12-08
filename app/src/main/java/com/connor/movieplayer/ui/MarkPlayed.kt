package com.connor.movieplayer.ui

import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.sync.PlaybackSync

/**
 * "Mark played" from a row's long-press menu: the same write a natural
 * finish makes. Locally, [PositionStore.markFinished] drops the resume
 * position and sets the finished marker, so the row grays out in place
 * (rows re-read the store on every write) and the state persists in the
 * store exactly like a played-out video. For sync, it then pushes the
 * finished state through [PlaybackSync] the way PlayerConnection.pushNow
 * does on STATE_ENDED (position = the known duration, finished = true,
 * plus the "stop" history point), so other devices see it as played too;
 * offline, PlaybackSync queues the push and flushes it later.
 */
internal suspend fun markPlayed(
    positions: PositionStore,
    sync: PlaybackSync,
    uri: String,
) {
    positions.markFinished(uri)
    val durationMs = positions.duration(uri)
    val at = sync.push(uri, durationMs, positions.getSpeed(uri), durationMs, finished = true)
    if (at != null) positions.setLastSync(uri, durationMs, at)
    sync.pushHistory(uri, durationMs, "stop")
}
