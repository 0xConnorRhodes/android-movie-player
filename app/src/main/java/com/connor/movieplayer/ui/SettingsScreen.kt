package com.connor.movieplayer.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import com.connor.movieplayer.App
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.ui.theme.contentOn
import java.net.URLDecoder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val settings = App.get().settings
    val library = App.get().library
    val selected = settings.accentState.value

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("Accent color", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Affects controls, sliders, and highlights throughout the app.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))

            SettingsStore.AccentPalette.chunked(4).forEach { rowColors ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    rowColors.forEach { color ->
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { settings.setAccent(color) },
                            contentAlignment = Alignment.Center
                        ) {
                            if (color == selected) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = "Selected",
                                    tint = contentOn(color)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                "Reset",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { settings.setAccent(SettingsStore.DefaultAccent) }
            )

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            PlaybackSyncSection(settings, library.roots())
        }
    }
}

@Composable
private fun PlaybackSyncSection(settings: SettingsStore, roots: List<String>) {
    var enabled by settings.syncEnabledState
    var root by settings.syncRootState
    var device by settings.deviceNameState
    var apiBase by settings.apiBaseState
    var showAdvanced by remember { mutableStateOf(false) }

    Text("Playback sync", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "Sync your position, speed, and seek history across devices via your " +
            "server, and keep it reconciled with Jellyfin.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Enable sync", fontWeight = FontWeight.Medium)
            Text(
                if (enabled) "On" else "Off",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = enabled, onCheckedChange = { enabled = it })
    }

    if (enabled) {
        Spacer(Modifier.height(16.dp))
        Text("Sync folder", style = MaterialTheme.typography.titleSmall)
        Text(
            "Pick the folder whose structure mirrors your Jellyfin library " +
                "(/server/jf_videos). Files outside it stay local-only.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))

        if (roots.isEmpty()) {
            Text(
                "No folders added yet. Add one from the Folders tab first.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        } else {
            roots.forEach { uri ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { root = if (root == uri) null else uri }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = root == uri, onClick = { root = if (root == uri) null else uri })
                    Spacer(Modifier.size(8.dp))
                    Text(friendlyRoot(uri))
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = device,
            onValueChange = { device = it.take(40) },
            label = { Text("Device name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "Advanced",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clickable { showAdvanced = !showAdvanced }
        )
        if (showAdvanced) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = apiBase,
                onValueChange = { apiBase = it.trim() },
                label = { Text("Server URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Best-effort human label for a SAF tree URI (e.g. "primary:Movies" -> "Movies"). */
private fun friendlyRoot(uri: String): String {
    val raw = try {
        Uri.parse(uri).lastPathSegment ?: uri
    } catch (_: Exception) {
        uri
    }
    val decoded = try {
        URLDecoder.decode(raw, "UTF-8")
    } catch (_: Exception) {
        raw
    }
    return decoded.substringAfterLast(':').ifEmpty { decoded }
}
