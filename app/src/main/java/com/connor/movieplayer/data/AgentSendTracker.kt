package com.connor.movieplayer.data

import com.connor.movieplayer.App
import com.connor.movieplayer.net.Telemetry

/**
 * Telemetry for the agent send path. Until 2026-12-25 the events
 * file had no event for a send at all, only the toolbar tap, so a
 * client-side timeout on a send the server actually delivered (the
 * stock 10-second read timeout against an endpoint that answers
 * after transcribing and delivering, 20-30 seconds for a voice
 * send) could only be diagnosed from the server journal. The tracked
 * send wraps one POST in four events that make such a failure
 * diagnosable from the events file alone:
 *
 *  - agent_send_attempt, once per POST: send_id, source (voice or
 *    typed), audio and image byte counts.
 *  - agent_send_ok: send_id, attempt duration, and whether the
 *    server answered status=duplicate for that send_id.
 *  - agent_send_fail: send_id, duration, the HTTP code when there is
 *    one, and the exact error text the composer shows (exception
 *    class and message for a client-side failure, response body for
 *    an HTTP failure).
 *  - agent_send_retry: send_id and the attempt number, for every
 *    repost of an already-attempted send_id (the voice sheet's
 *    Retry; the typed composer mints a fresh send_id per Send).
 *
 * Events land through the ordinary [Telemetry.event] path: gated by
 * the logging toggle, buffered, appended by the telemetry thread.
 */
fun trackedAgentSend(
    source: String,
    telemetry: Telemetry = App.get().telemetry,
    clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    attempts: MutableMap<String, Int> = mutableMapOf(),
    send: suspend (AgentSendPayload) -> AgentSendResult,
): suspend (AgentSendPayload) -> AgentSendResult = { payload ->
    val attempt = (attempts[payload.sendId] ?: 0) + 1
    attempts[payload.sendId] = attempt
    if (attempt > 1) {
        telemetry.event(
            "agent_send_retry",
            mapOf("send_id" to payload.sendId, "attempt" to attempt),
        )
    }
    telemetry.event(
        "agent_send_attempt",
        mapOf(
            "send_id" to payload.sendId,
            "source" to source,
            "audio_bytes" to payload.audioFile?.length(),
            "image_bytes" to payload.imageFile?.length(),
        ),
    )
    val startedAt = clockMs()
    val result = send(payload)
    val durationMs = clockMs() - startedAt
    when (result) {
        is AgentSendResult.Success -> telemetry.event(
            "agent_send_ok",
            mapOf(
                "send_id" to payload.sendId,
                "duration_ms" to durationMs,
                "duplicate" to (result.status == "duplicate"),
            ),
        )
        is AgentSendResult.Failure -> telemetry.event(
            "agent_send_fail",
            buildMap<String, Any?> {
                put("send_id", payload.sendId)
                put("duration_ms", durationMs)
                result.httpCode?.let { put("http_code", it) }
                put("error", result.rawError)
            },
        )
    }
    result
}
