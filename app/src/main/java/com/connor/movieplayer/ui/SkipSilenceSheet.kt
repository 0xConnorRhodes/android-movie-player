package com.connor.movieplayer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.connor.movieplayer.App
import com.connor.movieplayer.player.SkipSilencePreset
import com.connor.movieplayer.player.SkipSilenceTuning
import java.util.Locale

private fun fmtSeconds(v: Float): String = String.format(Locale.US, "%.2fs", v)

/**
 * Skip silence tuning sheet, opened by long-pressing the icon-only
 * toolbar toggle. Sized to its content (skipPartiallyExpanded, no
 * scroll container): preset chips, the two tuning sliders, a readout,
 * and the same on/off state as the toolbar toggle. Every change writes
 * SettingsStore immediately, so playback retunes live and the values
 * persist across restarts. Moving a slider off a preset's values shows
 * Custom instead of claiming that preset.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkipSilenceTuningSheet(onDismiss: () -> Unit) {
    val settings = App.get().settings
    val on by settings.skipSilence.collectAsState()
    val tuning by settings.skipSilenceTuning.collectAsState()
    val preset = tuning.preset()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Skip silence", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (on) "Skip silence on" else "Skip silence off",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(
                    checked = on,
                    onCheckedChange = { settings.setSkipSilence(it) },
                    modifier = Modifier.semantics {
                        contentDescription = "Skip silence switch"
                    },
                )
            }
            Spacer(Modifier.height(16.dp))
            Row {
                SkipSilencePreset.entries.forEach { p ->
                    FilterChip(
                        selected = preset == p,
                        onClick = { settings.setSkipSilenceTuning(p.tuning) },
                        label = { Text(p.label) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                if (preset == null) {
                    FilterChip(
                        selected = true,
                        onClick = {},
                        label = { Text("Custom") },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Silence kept", Modifier.weight(1f))
                Text(fmtSeconds(tuning.keptSeconds))
            }
            Slider(
                value = tuning.keptSeconds,
                valueRange = SkipSilenceTuning.MIN_KEPT_SECONDS..SkipSilenceTuning.MAX_KEPT_SECONDS,
                steps = 39,
                onValueChange = {
                    settings.setSkipSilenceTuning(tuning.copy(keptSeconds = it))
                },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.semantics {
                    contentDescription = "Silence kept slider"
                },
            )
            Text(
                "Silence kept around each cut",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Shortest pause", Modifier.weight(1f))
                Text(fmtSeconds(tuning.shortestSeconds))
            }
            Slider(
                value = tuning.shortestSeconds,
                valueRange =
                    SkipSilenceTuning.MIN_SHORTEST_SECONDS..SkipSilenceTuning.MAX_SHORTEST_SECONDS,
                steps = 57,
                onValueChange = {
                    settings.setSkipSilenceTuning(tuning.copy(shortestSeconds = it))
                },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.semantics {
                    contentDescription = "Shortest pause slider"
                },
            )
            Text(
                "Shortest pause worth skipping",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Keeping ${fmtSeconds(tuning.keptSeconds)} around each cut, " +
                    "skipping pauses of ${fmtSeconds(tuning.shortestSeconds)} or longer",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
