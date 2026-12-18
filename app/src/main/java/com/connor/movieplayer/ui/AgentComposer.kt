package com.connor.movieplayer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.connor.movieplayer.data.AgentSendPayload
import com.connor.movieplayer.data.AgentSendResult
import com.connor.movieplayer.data.newAgentSendId
import kotlinx.coroutines.launch

/**
 * The Ask agent composer: one fixed panel over the player, the
 * captured frame at the left, the video file and position beside it,
 * the message field below, and Cancel / Send. Sized to its content,
 * never scrollable. A failed send keeps the composer open with the
 * RAW server error shown (never a sanitized message) and the draft
 * intact, so Send can be retried as-is.
 *
 * [send] performs the actual POST (the player screen wires it to
 * [com.connor.movieplayer.data.sendToAgent] with the configured
 * endpoint and token; tests pass a fake). The composer is the
 * fallback path of the voice-first flow: [initialError] carries the
 * raw permission/recorder error when it opened as a fallback, shown
 * where a failed send's raw error appears.
 */
@Composable
fun AgentComposer(
    frameBitmap: android.graphics.Bitmap?,
    fileName: String,
    videoPath: String,
    videoTitle: String,
    positionMs: Long,
    initialError: String? = null,
    onDismiss: () -> Unit,
    send: suspend (AgentSendPayload) -> AgentSendResult,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember(initialError) { mutableStateOf(initialError) }

    Dialog(
        onDismissRequest = { if (!sending) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .testTag("agent_composer"),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x33000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (frameBitmap != null) {
                            Image(
                                bitmap = frameBitmap.asImageBitmap(),
                                contentDescription = "Captured video frame",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(84.dp),
                            )
                        } else {
                            Text("no frame", color = Color.White, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            fileName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Position: ${formatTime(positionMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "Frame and position are attached to the message.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Message your agent") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_message_field"),
                )
                error?.let { e ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        e,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent_error"),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = !sending,
                        onClick = onDismiss,
                    ) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !sending && draft.isNotBlank(),
                        onClick = {
                            val payload = AgentSendPayload(
                                sendId = newAgentSendId(),
                                message = draft.trim(),
                                videoPath = videoPath,
                                videoTitle = videoTitle,
                                positionMs = positionMs,
                                imageFile = com.connor.movieplayer.data.agentFrameFile(context)
                                    .takeIf { it.isFile && it.length() > 0 },
                            )
                            sending = true
                            error = null
                            scope.launch {
                                val result = send(payload)
                                sending = false
                                when (result) {
                                    is AgentSendResult.Success -> onDismiss()
                                    is AgentSendResult.Failure -> error = result.rawError
                                }
                            }
                        },
                        modifier = Modifier.testTag("agent_send_button"),
                    ) { Text(if (sending) "Sending…" else "Send") }
                }
            }
        }
    }
}
