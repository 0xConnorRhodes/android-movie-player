package com.connor.movieplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Clip file naming: what Connor typed wins; a blank field falls back to the
 * auto-generated default at save time only. The field itself starts empty —
 * the old behavior pre-filled the generated title, so saving a clip under
 * your own name meant wiping that long string out of the box first.
 */
internal object ClipNaming {
    /** Auto-generated fallback: <video title without extension>_<A stamp>_<B stamp>. */
    fun defaultName(title: String, startMs: Long, endMs: Long): String =
        title.substringBeforeLast('.') + "_" + stamp(startMs) + "_" + stamp(endMs)

    /** The saved clip's name base: trimmed typed name, or [default] when blank. */
    fun resolveName(typed: String, default: String): String =
        typed.trim().ifEmpty { default }

    /** filename stamp: h-m-s zero-padded, dashes for filesystem safety. */
    private fun stamp(ms: Long): String {
        val s = ms / 1000
        return "%02d-%02d-%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }
}

/**
 * The trim overlay's name field + Save button, one unit so the field state
 * and its fallback live together. The field starts empty with a "My clip"
 * placeholder; Save resolves the name via [ClipNaming] and hands the name
 * base to [onSave]. The field's text is never back-filled from the default.
 */
@Composable
internal fun ClipNameRow(
    defaultName: String,
    exporting: Boolean,
    onSave: (String) -> Unit,
) {
    var clipName by remember { mutableStateOf("") }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = clipName,
            onValueChange = { clipName = it.take(120) },
            label = { Text("Clip name") },
            placeholder = { Text("My clip") },
            singleLine = true,
            enabled = !exporting,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(22.dp))
                .background(
                    if (exporting) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    else MaterialTheme.colorScheme.primary
                )
                .clickable(enabled = !exporting) {
                    onSave(ClipNaming.resolveName(clipName, defaultName))
                }
                .padding(horizontal = 22.dp, vertical = 14.dp)
        ) {
            if (exporting) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        "Save",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
