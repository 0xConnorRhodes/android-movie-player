package com.connor.movieplayer.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.connor.movieplayer.App
import com.connor.movieplayer.data.AdbImport
import com.connor.movieplayer.data.ImportBundle
import com.connor.movieplayer.data.ImportSectionResult
import com.connor.movieplayer.data.InvalidBundleException
import com.connor.movieplayer.data.SettingsImport
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.data.WrongAppException
import com.connor.movieplayer.data.testAgentConnection
import com.connor.movieplayer.net.ConnectionTestResult
import com.connor.movieplayer.net.PlaybackApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs the per-section connection tests after an import. Swappable
 *  so the section renders in JVM tests without the app graph. */
fun interface ImportTester {
    suspend fun run(store: SettingsStore, applied: List<String>): List<ImportSectionResult>
}

/** The real probes: exactly the calls each section's own Test
 *  connection button makes, against the store as it now stands.
 *  Sections the import did not fill are not probed. */
object RealImportTester : ImportTester {
    override suspend fun run(
        store: SettingsStore,
        applied: List<String>,
    ): List<ImportSectionResult> {
        val results = mutableListOf<ImportSectionResult>()
        val hasCreds = store.syncCredentials() != null
        if (applied.any { SettingsImport.FIELD_SECTIONS[it] == "Playback sync" }) {
            if (hasCreds) {
                val r = PlaybackApi().testConnection(
                    store.apiBase, store.syncUsername.trim(), store.syncPassword,
                )
                results += ImportSectionResult(
                    "Playback sync",
                    r is ConnectionTestResult.Success,
                    when (r) {
                        is ConnectionTestResult.Success -> "OK (HTTP ${r.code})"
                        is ConnectionTestResult.Failure -> r.message
                    },
                )
            } else {
                results += ImportSectionResult(
                    "Playback sync", false,
                    "Incomplete: server URL, username, and password are all needed.",
                )
            }
        }
        if (applied.any { SettingsImport.FIELD_SECTIONS[it] == "Ask agent" }) {
            if (store.agentUrl.isNotBlank() && store.agentToken.isNotEmpty()) {
                val r = testAgentConnection(store.agentUrl, store.agentToken)
                results += ImportSectionResult(
                    "Ask agent",
                    r is ConnectionTestResult.Success,
                    when (r) {
                        is ConnectionTestResult.Success -> "OK (HTTP ${r.code})"
                        is ConnectionTestResult.Failure -> r.message
                    },
                )
            } else {
                results += ImportSectionResult(
                    "Ask agent", false, "Incomplete: endpoint URL and token are both needed.",
                )
            }
        }
        if (applied.contains("catalogUrl") && store.catalogUrl.isNotBlank()) {
            if (hasCreds) {
                val detail = App.get().catalogApi.testConnection(
                    store.catalogUrl, store.syncUsername.trim(), store.syncPassword,
                )
                results += ImportSectionResult("Downloads", detail.startsWith("OK"), detail)
            } else {
                results += ImportSectionResult(
                    "Downloads", false,
                    "Needs the sync username and password (import the Playback sync fields).",
                )
            }
        }
        return results
    }
}

/**
 * Settings import: pick (or be handed) a settings bundle from the
 * synced settings folder, see which sections it fills, approve once,
 * and every value lands in the same store the settings page writes.
 * The connection sections are then probed and the raw outcomes are
 * shown: OK (HTTP …) or the probe's error text, nothing friendlier.
 *
 * Values are never displayed: the summary names fields, the results
 * name sections. One approval tap stands between the file and the
 * store, and a bundle addressed to another app is refused outright.
 */
@Composable
internal fun ImportSection(
    settings: SettingsStore,
    pendingUri: Uri? = null,
    onPendingConsumed: () -> Unit = {},
    tester: ImportTester = RealImportTester,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var bundle by remember { mutableStateOf<ImportBundle?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var applying by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<ImportSectionResult>?>(null) }

    suspend fun loadBundle(uri: Uri) {
        try {
            val text = withContext(Dispatchers.IO) {
                context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.use { it.readText() }
                    ?: throw InvalidBundleException("Could not read the selected file.")
            }
            val parsed = SettingsImport.parse(text)
            error = null
            results = null
            bundle = parsed
        } catch (e: WrongAppException) {
            bundle = null
            results = null
            error = e.message
        } catch (e: Exception) {
            bundle = null
            results = null
            error = e.message ?: e.toString()
        }
    }

    // A bundle opened from outside (the synced folder's file browser
    // → open with this app) arrives here as a pending Uri; take it
    // once and clear the hand-off so a screen change does not
    // re-offer the same file.
    LaunchedEffect(pendingUri) {
        if (pendingUri != null) {
            loadBundle(pendingUri)
            onPendingConsumed()
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) scope.launch { loadBundle(uri) } }

    Text("Import settings", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        "Fill the connection sections from a settings file in your synced " +
            "folder. You approve what it changes before anything is written.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))

    if (bundle == null && error == null && results == null) {
        Text(
            "Choose settings file",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable { picker.launch(IMPORT_MIME_TYPES) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
        )
    }

    bundle?.let { parsed ->
        Spacer(Modifier.height(4.dp))
        val bySection: Map<String?, List<String>> = parsed.fields.entries.groupBy(
            { entry -> SettingsImport.FIELD_SECTIONS[entry.key] },
            { entry -> entry.key },
        )
        val sections = bySection.keys.filterNotNull()
        if (sections.isNotEmpty()) {
            Text(
                "Fills: " + sections.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
            )
            bySection[null]?.let { skipped ->
                Text(
                    "Not used by this app: " + skipped.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(
                "No fields this app uses.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row {
            Button(
                onClick = {
                    if (applying) return@Button
                    applying = true
                    scope.launch {
                        val b = bundle
                        if (b != null) {
                            val applied = SettingsImport.apply(b, settings)
                            results = tester.run(settings, applied)
                            bundle = null
                        }
                        applying = false
                    }
                },
                enabled = !applying && sections.isNotEmpty(),
            ) {
                Text(if (applying) "Importing…" else "Import")
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = {
                bundle = null
                error = null
            }) {
                Text("Cancel")
            }
        }
    }

    error?.let { message ->
        Spacer(Modifier.height(4.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            "Choose a different file",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable { picker.launch(IMPORT_MIME_TYPES) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
        )
    }

    results?.let { lines ->
        Spacer(Modifier.height(8.dp))
        Column {
            lines.forEach { line ->
                Text(
                    "${line.section}: ${line.detail}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (line.ok) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                )
            }
            if (lines.isEmpty()) {
                Text(
                    "Imported. No connection sections were filled, so nothing was probed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Choose another settings file",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable { picker.launch(IMPORT_MIME_TYPES) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
        )
    }

    // The ADB pairing: when allowed, an adb shell can apply a bundle
    // for this app without the tap (data/AdbImport.kt). Toggled here
    // so it can also be revoked without touching app data.
    var adbAllowed by remember { mutableStateOf(AdbImport.approved(context)) }
    Spacer(Modifier.height(4.dp))
    Row {
        Text(
            "ADB import: " + if (adbAllowed) "always allowed" else "asks every time",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
        )
        Text(
            if (adbAllowed) "Revoke" else "Allow",
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable {
                    AdbImport.setApproved(context, !adbAllowed)
                    adbAllowed = !adbAllowed
                }
                .padding(vertical = 8.dp, horizontal = 4.dp),
        )
    }
}

private val IMPORT_MIME_TYPES =
    arrayOf("application/json", "text/plain", "application/octet-stream")
