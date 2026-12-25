package com.connor.movieplayer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.Slider
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.App
import com.connor.movieplayer.BrightnessHold
import com.connor.movieplayer.PlayerAction
import com.connor.movieplayer.PlayerGesture
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.data.ThemeMode
import com.connor.movieplayer.data.testAgentConnection
import com.connor.movieplayer.net.ConnectionTestResult
import com.connor.movieplayer.net.PlaybackApi
import com.connor.movieplayer.player.Preamp
import com.connor.movieplayer.ui.theme.contentOn
import com.connor.movieplayer.downloads.DownloadLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenGestures: () -> Unit,
    pendingImportUri: Uri? = null,
    onPendingImportConsumed: () -> Unit = {},
) {
    val settings = App.get().settings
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
            ImportSection(
                settings,
                pendingUri = pendingImportUri,
                onPendingConsumed = onPendingImportConsumed,
            )

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            ThemeSection(settings)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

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

            PreampSection(settings)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            GesturesEntry(onOpen = onOpenGestures)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            PlaybackSyncSection(settings)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            DownloadsSection(settings)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            AgentSection(settings)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            LoggingSection(settings)

            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))

            ClipsSection(settings)
        }
    }
}

/** Theme choice: System follows the device, Light and Dark pin it. */
@Composable
internal fun ThemeSection(settings: SettingsStore) {
    Text("Theme", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "System follows the device theme. Light and Dark stay put " +
            "when the device theme changes.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            ThemeMode.SYSTEM to "System",
            ThemeMode.LIGHT to "Light",
            ThemeMode.DARK to "Dark",
        ).forEach { (mode, label) ->
            FilterChip(
                selected = settings.themeModeState.value == mode,
                onClick = { settings.setThemeMode(mode) },
                label = { Text(label) },
            )
        }
    }
}

/** Settings row that opens the Gestures page; the assignments
 *  themselves live there so this page stays short. */
@Composable
private fun GesturesEntry(onOpen: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Gestures", fontWeight = FontWeight.Medium)
            Text(
                "Which gestures trigger each player action.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "Edit",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(12.dp)
        )
    }
}

/** The Gestures page: every gesture assignment, nothing else. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GesturesScreen(onBack: () -> Unit) {
    val settings = App.get().settings

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Gestures") },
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
            GestureSection(settings)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun GestureSection(settings: SettingsStore) {
    val map by settings.gestureMapState

    Text("Player gestures", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "Pick which gestures trigger each player action. A gesture drives one " +
            "action at a time — turning one on here takes it over from its " +
            "previous action. Changes apply immediately.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    PlayerAction.entries.filter { it != PlayerAction.NONE }.forEach { action ->
        Text(action.label, fontWeight = FontWeight.Medium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)
        ) {
            PlayerGesture.entries.forEach { gesture ->
                val selected = map[gesture] == action
                FilterChip(
                    selected = selected,
                    onClick = {
                        settings.setGestureAction(
                            gesture,
                            if (selected) PlayerAction.NONE else action
                        )
                    },
                    label = { Text(gesture.label) }
                )
            }
        }
    }

    Text(
        "Reset to defaults",
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable { settings.resetGestures() }
    )

    Spacer(Modifier.height(24.dp))
    Text("Brightness hold duration", fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(4.dp))
    Text(
        "How long a tap-and-hold must be held, in milliseconds, before " +
            "the brightness slider arms. One value for both holds: the " +
            "two-finger tap-and-hold and the tap then tap-and-hold. " +
            "Accepted range ${BrightnessHold.MIN_MS} to ${BrightnessHold.MAX_MS} ms; " +
            "values outside it are clamped. Changes apply to the next gesture.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))
    // Local text, committed on every keystroke like the other text
    // fields: digits only, and the store clamps to the accepted
    // range, so an empty or partial entry never writes a bad value
    // (a blank field parses to nothing and leaves the setting as is).
    var holdText by remember { mutableStateOf(settings.brightnessHoldMs.toString()) }
    OutlinedTextField(
        value = holdText,
        onValueChange = { input ->
            holdText = input.filter { it.isDigit() }.take(4)
            holdText.toLongOrNull()?.let { settings.setBrightnessHoldMs(it) }
        },
        label = { Text("Brightness hold duration (ms)") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ClipsSection(settings: SettingsStore) {
    val tree by settings.clipsTreeState
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) settings.setClipsTree(uri) }

    Text("Clips", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "\"Make a clip\" in the player copies the selected span into a new " +
            "file without re-encoding.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Clips folder", fontWeight = FontWeight.Medium)
            Text(
                text = tree?.let {
                    runCatching {
                        DocumentFile.fromTreeUri(context, Uri.parse(it))?.name
                    }.getOrNull() ?: it
                } ?: "Next to the video, in a \"Clips\" subfolder",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            if (tree == null) "Choose" else "Change",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable { picker.launch(null) }
                .padding(12.dp)
        )
    }
    if (tree != null) {
        Text(
            "Reset to next-to-video",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clickable { settings.setClipsTree(null) }
        )
    }
}

@Composable
private fun PlaybackSyncSection(settings: SettingsStore) {
    var enabled by settings.syncEnabledState
    var device by settings.deviceNameState
    var apiBase by settings.apiBaseState
    var username by settings.syncUsernameState
    var password by settings.syncPasswordState
    var testResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Text("Playback sync", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "Sync your position, speed, and seek history across devices via your " +
            "server.",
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
        Switch(checked = enabled, onCheckedChange = { settings.setSyncEnabled(it) })
    }

    if (enabled) {
        Spacer(Modifier.height(16.dp))
        Text(
            "Sync folder is selected automatically (the granted folder that " +
                "mirrors your video library).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = device,
            onValueChange = { settings.setDeviceName(it.take(40)) },
            label = { Text("Device name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = apiBase,
            onValueChange = { settings.setApiBase(it.trim()) },
            label = { Text("Server URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = username,
            onValueChange = { settings.setSyncUsername(it.trim()) },
            label = { Text("Server username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { settings.setSyncPassword(it) },
            label = { Text("Server password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        if (settings.syncCredentials() == null) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Sync is not set up yet: enter the server URL, your " +
                    "username, and your password. You only do this once; " +
                    "it is stored on this device only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    if (testing) return@Button
                    testing = true
                    testResult = null
                    scope.launch {
                        // Tests the values as typed, saved or not: the
                        // fields persist on every keystroke, but the call
                        // reads the field state directly either way.
                        val result = PlaybackApi().testConnection(
                            apiBase, username.trim(), password
                        )
                        testResult = result
                        testing = false
                    }
                },
                enabled = !testing
            ) {
                Text(if (testing) "Testing…" else "Test connection")
            }
            testResult?.let { result ->
                Spacer(Modifier.width(12.dp))
                Text(
                    when (result) {
                        is ConnectionTestResult.Success -> "OK (HTTP ${result.code})"
                        is ConnectionTestResult.Failure -> result.message
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when (result) {
                        is ConnectionTestResult.Success -> MaterialTheme.colorScheme.primary
                        is ConnectionTestResult.Failure -> MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Ask agent: the snowflake on the player toolbar sends your agent a
 * message about the video you are watching — file, position, and the
 * current frame as an image — to the endpoint and token entered
 * here. Same endpoint and token the Notes app's Send to Agent uses;
 * nothing is baked into the app.
 */
@Composable
internal fun AgentSection(settings: SettingsStore) {
    var url by settings.agentUrlState
    // The token field is write-only: it holds what was typed this
    // session and never echoes the stored token back. It persists on
    // every keystroke, not on Done or focus loss: a paste followed by
    // leaving this screen fires neither — the field leaves composition
    // still focused, and no focus-loss callback runs on disposal. That
    // exact path used to drop the token (v149 shipped it; the Send
    // then reported the section unconfigured). Write-through matches
    // every other field in this screen, so the store always holds
    // exactly what the fields show, and Test connection reads the
    // same values the send path does.
    var tokenField by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val configured = url.isNotBlank() && settings.agentToken.isNotEmpty()

    Text("Ask agent", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "The snowflake on the player toolbar sends your agent a message " +
            "about the video you are watching: the file, your position, " +
            "and the current frame as an image. Off until an endpoint " +
            "URL and token are set here.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    OutlinedTextField(
        value = url,
        onValueChange = { settings.setAgentUrl(it) },
        label = { Text("Agent endpoint URL") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = tokenField,
        onValueChange = {
            tokenField = it
            settings.setAgentToken(it)
        },
        label = { Text(if (settings.agentToken.isEmpty()) "Agent token (not set)" else "Agent token (set — type to replace)") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
        supportingText = {
            Text(
                if (configured) "Ask agent is configured. Changes apply on the next send."
                else "Both fields are needed; the token is stored encrypted on this device.",
                style = MaterialTheme.typography.bodySmall
            )
        },
    )

    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = {
                if (testing) return@Button
                testing = true
                testResult = null
                scope.launch {
                    // The same values the send path reads: the store
                    // fields Send receives (the token persists on
                    // every change, so the store is exactly what is
                    // on screen).
                    val result = testAgentConnection(
                        settings.agentUrl, settings.agentToken
                    )
                    testResult = result
                    testing = false
                }
            },
            enabled = !testing
        ) {
            Text(if (testing) "Testing…" else "Test connection")
        }
        testResult?.let { result ->
            Spacer(Modifier.width(12.dp))
            Text(
                when (result) {
                    is ConnectionTestResult.Success -> "OK (HTTP ${result.code})"
                    is ConnectionTestResult.Failure -> result.message
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (result) {
                    is ConnectionTestResult.Success -> MaterialTheme.colorScheme.primary
                    is ConnectionTestResult.Failure -> MaterialTheme.colorScheme.error
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun LoggingSection(settings: SettingsStore) {
    var enabled by settings.loggingEnabledState
    var message by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    Text("Diagnostic logging", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "Writes playback diagnostics and crash records to files on this " +
            "device only. Nothing is sent anywhere. The files are in " +
            "Android/data/com.connor.movieplayer/files, so a file manager " +
            "can open and share them. Off by default: while off, nothing " +
            "is written at all.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Enable logging", fontWeight = FontWeight.Medium)
            Text(
                if (enabled) "On" else "Off",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = enabled, onCheckedChange = { settings.setLoggingEnabled(it) })
    }

    Spacer(Modifier.height(12.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                message = null
                val file = App.get().telemetry.eventsFile()
                if (file == null) {
                    message = "No log file yet. Nothing has been recorded."
                } else {
                    shareLogFile(context, file)
                }
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Share log", fontWeight = FontWeight.Medium)
            Text(
                "Opens the share sheet with the events log attached.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "Share",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(12.dp)
        )
    }
    message?.let {
        Spacer(Modifier.height(8.dp))
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Opens the share sheet for the local telemetry events file. The
 * authority matches the FileProvider in the app manifest
 * (${applicationId}.diagnosticsprovider).
 */
private fun shareLogFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(
        context,
        context.packageName + ".diagnosticsprovider",
        file,
    )
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/json")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}

@Composable
private fun PreampSection(settings: SettingsStore) {
    var gain by remember { mutableStateOf(settings.defaultGainDb) }
    Column {
        Text("Default preamp", style = MaterialTheme.typography.titleMedium)
        Text(
            "Applied to videos without their own dB override. True dB in " +
                "0.5 dB steps, same scale as the podcasts and audiobook players.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = gain,
                onValueChange = { gain = it },
                onValueChangeFinished = { settings.setDefaultGainDb(gain) },
                valueRange = Preamp.MIN_DB..Preamp.MAX_DB,
                steps = Preamp.sliderSteps(),
                modifier = Modifier.weight(1f)
            )
            Text(
                "${Preamp.formatDb(gain)} dB",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
    }
}

/**
 * Downloads: the catalog server URL and the Wi-Fi rule. The library
 * itself is always the full server catalog merged with the files on
 * this device; remote videos download to the same relative path
 * under the chosen folder.
 */
@Composable
private fun DownloadsSection(settings: SettingsStore) {
    var wifiOnly by settings.wifiOnlyDownloadsState
    var url by settings.catalogUrlState
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val catalogError = App.get().catalog.lastError
        .collectAsState().value

    Text("Downloads", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "Browse the full library from your server (local files plus " +
            "everything in the catalog) and download the videos you " +
            "want on this device.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(12.dp))

    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = url,
        onValueChange = { settings.setCatalogUrl(it) },
        label = { Text("Catalog server URL") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        "Uses your sync username and password above. Nothing " +
            "else to enter.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = {
                if (testing) return@Button
                testing = true
                testResult = null
                scope.launch {
                    testResult = App.get().catalogApi.testConnection(
                        url,
                        settings.syncUsername,
                        settings.syncPassword,
                    )
                    testing = false
                }
            },
            enabled = !testing
        ) {
            Text(if (testing) "Testing" else "Test connection")
        }
        testResult?.let { result ->
            Spacer(Modifier.width(12.dp))
            Text(
                result,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
        }
    }
    catalogError?.let { error ->
        Spacer(Modifier.height(8.dp))
        Text(
            "Last catalog refresh failed: $error",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Download on Wi-Fi only", fontWeight = FontWeight.Medium)
            Text(
                "Waiting downloads can be started one at a time " +
                    "with Download now.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = wifiOnly,
            onCheckedChange = {
                settings.setWifiOnlyDownloads(it)
                if (!it) App.get().downloads.kick()
            }
        )
    }

    val activityContext = LocalContext.current
    var sdCard by settings.sdCardDownloadsState
    // Re-checked when the toggle flips or the section recomposes; a
    // card inserted while this screen stays open is picked up on the
    // next recomposition.
    val cardPresent by produceState(false, sdCard) {
        value = withContext(Dispatchers.IO) {
            DownloadLocation.cardRoot(activityContext) != null
        }
    }
    Spacer(Modifier.height(16.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = sdCard,
                role = Role.Switch,
                onValueChange = { settings.setSdCardDownloads(it) },
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Download to SD card", fontWeight = FontWeight.Medium)
            Text(
                when {
                    !sdCard -> "Off: new downloads go to internal storage."
                    cardPresent ->
                        "New downloads go to the app's folder on the " +
                            "SD card. Videos already downloaded stay put."
                    else ->
                        "No SD card found: new downloads go to internal " +
                            "storage until one is inserted."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = sdCard, onCheckedChange = null)
    }
}
