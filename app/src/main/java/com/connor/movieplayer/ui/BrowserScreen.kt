package com.connor.movieplayer.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.text.KeyboardOptions
import com.connor.movieplayer.App
import com.connor.movieplayer.data.BrowseItem
import com.connor.movieplayer.data.FolderListing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Folder listing embedded in the Home "Folders" tab.
 * No Scaffold / NowPlayingBar — the host owns chrome around this content.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderBrowser(
    screen: BrowseTarget,
    canNavigateUp: Boolean,
    onNavigateUp: () -> Unit,
    onOpenSubfolder: (name: String) -> Unit,
    onPlayFile: (uri: String, title: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var refreshKey by remember { mutableStateOf(0) }
    var folderRef by remember { mutableStateOf<DocumentFile?>(null) }

    val listing by produceState<List<BrowseItem>?>(
        initialValue = null,
        screen,
        refreshKey,
    ) {
        val started = android.os.SystemClock.elapsedRealtime()
        val (resolved, items) = withContext(Dispatchers.IO) {
            val doc = resolveFolder(context, screen)
            val list = runCatching {
                doc?.let {
                    FolderListing.list(context, Uri.parse(screen.rootUri), it)
                }
            }.getOrDefault(emptyList())
            doc to (list ?: emptyList())
        }
        folderRef = resolved
        App.get().telemetry.event(
            "folder_open",
            mapOf(
                "folder" to screen.displayName,
                "path" to screen.childPath.joinToString("/"),
                "resolved" to (resolved != null),
                "childCount" to items.size,
                "ms" to (android.os.SystemClock.elapsedRealtime() - started),
            ),
        )
        value = items
    }

    var pendingDelete by remember { mutableStateOf<String?>(null) }
    // Name being renamed + whether it is a file (fixed extension) or folder.
    var pendingRename by remember { mutableStateOf<RenameTarget?>(null) }
    // Multi-selection of media files, keyed by file name (the list key).
    // Reset when the folder changes.
    var selectedNames by remember(screen.rootUri, screen.childPath) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var pendingBulkDelete by remember { mutableStateOf(false) }
    BackHandler(enabled = selectedNames.isNotEmpty()) { selectedNames = emptySet() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            FolderHeader(
                screen = screen,
                canNavigateUp = canNavigateUp,
                onNavigateUp = onNavigateUp,
            )

            when (val list = listing) {
                null -> Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }

                else -> if (list.isEmpty()) {
                    EmptyFolder(Modifier.weight(1f))
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        items(list, key = { it.name }) { item ->
                            when (item) {
                                is BrowseItem.Dir -> DirRow(
                                    name = item.name,
                                    isEmpty = item.isEmpty,
                                    onClick = { onOpenSubfolder(item.name) },
                                    onRename = { pendingRename = RenameTarget(item.name, isFile = false) },
                                    onDelete = { pendingDelete = item.name },
                                )
                                is BrowseItem.Media -> FileRow(
                                    item = item,
                                    isSelected = item.name in selectedNames,
                                    selectionActive = selectedNames.isNotEmpty(),
                                    onIconClick = {
                                        selectedNames = toggleSelected(selectedNames, item.name)
                                    },
                                    onClick = {
                                        if (selectedNames.isNotEmpty()) {
                                            selectedNames = toggleSelected(selectedNames, item.name)
                                        } else {
                                            onPlayFile(item.uri, item.name)
                                        }
                                    },
                                    onRename = { pendingRename = RenameTarget(item.name, isFile = true) },
                                    onDelete = { pendingDelete = item.name },
                                )
                            }
                        }
                    }
                }
            }

            // Bulk bar takes the bottom slot of this content area, which
            // the host Scaffold places above the now-playing bar and the
            // bottom navigation, so it never overlaps or is hidden by them.
            BulkActionBar(
                count = selectedNames.size,
                onDelete = { pendingBulkDelete = true },
                onClear = { selectedNames = emptySet() },
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (pendingBulkDelete && selectedNames.isNotEmpty()) {
        val count = selectedNames.size
        AlertDialog(
            onDismissRequest = { pendingBulkDelete = false },
            title = { Text("Delete $count files?") },
            text = { Text("This permanently deletes $count files from storage.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = selectedNames.toList()
                        pendingBulkDelete = false
                        val folder = folderRef
                        scope.launch {
                            val deleted = withContext(Dispatchers.IO) {
                                targets.count { folder?.findFile(it)?.delete() == true }
                            }
                            selectedNames = emptySet()
                            if (deleted > 0) {
                                refreshKey++
                            } else {
                                snackbarHostState.showSnackbar(
                                    "Could not delete — folder may be read-only. " +
                                        "Re-add it via the + button."
                                )
                            }
                        }
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkDelete = false }) { Text("Cancel") }
            },
        )
    }

    pendingRename?.let { target ->
        RenameDialog(
            initialName = target.name,
            isFile = target.isFile,
            onExecute = { newName -> executeRename(folderRef, target.name, newName) },
            onDone = { success ->
                pendingRename = null
                if (success) refreshKey++
            },
        )
    }

    pendingDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete \"$name\"?") },
            text = {
                Text(
                    "This permanently deletes the " +
                        "${if (name.contains('.')) "file" else "folder"} from storage."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = name
                        pendingDelete = null
                        val folder = folderRef
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                folder?.findFile(target)?.delete() == true
                            }
                            if (ok) {
                                refreshKey++
                            } else {
                                snackbarHostState.showSnackbar(
                                    "Could not delete — folder may be read-only. " +
                                        "Re-add it via the + button."
                                )
                            }
                        }
                    }
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

/** A folder/file row queued for the rename dialog, with what it is. */
private data class RenameTarget(val name: String, val isFile: Boolean)

/** Rename the real file/folder [oldName] inside the current SAF folder.
 *  The dialog stays composed while this runs, so the result (list refresh on
 *  success, inline error otherwise) always lands. */
private suspend fun executeRename(
    folder: DocumentFile?,
    oldName: String,
    newName: String,
): RenameResult = withContext(Dispatchers.IO) {
    when {
        folder == null -> RenameResult.Blocked("Folder unavailable — close and reopen it.")
        folder.findFile(oldName)?.renameTo(newName) == true -> RenameResult.Ok
        else -> RenameResult.Blocked(
            "Could not rename — folder may be read-only, or the name is already taken."
        )
    }
}

/**
 * Rename dialog for the Folders tab, modeled on the Notes app's
 * RenameDialog: field prefilled with the name (extension stripped for files
 * and shown as a fixed suffix), live validation, busy state, and a blocked
 * operation keeps the dialog open with the error. Calls [onDone] with true
 * on success, false on dismiss/failure-dismiss.
 */
@Composable
private fun RenameDialog(
    initialName: String,
    isFile: Boolean,
    onExecute: suspend (newName: String) -> RenameResult,
    onDone: (success: Boolean) -> Unit,
) {
    val extension = RenameSupport.extensionOf(initialName, isFile)
    var name by remember { mutableStateOf(RenameSupport.baseName(initialName, isFile)) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val liveError = RenameSupport.validationError(name)
    val shownError = error ?: liveError
    val valid = liveError == null && !busy

    AlertDialog(
        onDismissRequest = { if (!busy) onDone(false) },
        title = { Text(if (isFile) "Rename file" else "Rename folder") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (isFile) "File name" else "Folder name") },
                    suffix = if (extension.isNotEmpty()) { { Text(extension) } } else null,
                    isError = shownError != null,
                    supportingText = shownError?.let { { Text(it) } },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                Text(
                    "Only the name changes — the ${if (isFile) "file's" else "folder's"} contents stay untouched.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        when (val r = onExecute(RenameSupport.buildName(name, extension))) {
                            is RenameResult.Ok -> onDone(true)
                            is RenameResult.Blocked -> {
                                error = r.message
                                busy = false
                            }
                        }
                    }
                },
            ) { Text("Rename") }
        },
        dismissButton = {
            TextButton(onClick = { if (!busy) onDone(false) }) { Text("Cancel") }
        },
    )
}

@Composable
private fun FolderHeader(
    screen: BrowseTarget,
    canNavigateUp: Boolean,
    onNavigateUp: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canNavigateUp) {
            IconButton(onClick = onNavigateUp) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up")
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text(
                screen.displayName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (screen.breadcrumb.size > 1) {
                Text(
                    screen.breadcrumb.dropLast(1).joinToString(" / "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DirRow(
    name: String,
    isEmpty: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val menuState = rememberLongPressMenuState()
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .longPressMenu(menuState, onClick)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Icon(
            Icons.Filled.Folder,
            contentDescription = null,
            tint = if (isEmpty) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.size(40.dp),
        )
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (isEmpty) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
            } else {
                Color.Unspecified
            },
            modifier = Modifier.padding(start = 12.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        }

        MediaRowMenu(
            expanded = menuState.expanded,
            pressOffset = menuState.pressOffset,
            onDismiss = { menuState.dismiss() },
            onRemove = null,
            onDelete = onDelete,
            onRename = onRename,
            deleteLabel = "Delete folder",
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: BrowseItem.Media,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    isSelected: Boolean = false,
    selectionActive: Boolean = false,
    onIconClick: () -> Unit = {},
) {
    val menuState = rememberLongPressMenuState()
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else Color.Transparent
                )
                .longPressMenu(menuState, onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant,
                    CircleShape,
                )
                .combinedClickable(
                    onClick = onIconClick,
                    onLongClick = { menuState.open() },
                )
                .semantics {
                    contentDescription =
                        if (isSelected) "Deselect ${item.name}" else "Select ${item.name}"
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when {
                    isSelected -> Icons.Filled.Check
                    item.isVideo -> Icons.Filled.VideoFile
                    else -> Icons.Filled.MusicNote
                },
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ResumeHint(item.uri)
        }
        Icon(
            Icons.Filled.PlayCircle,
            contentDescription = "Play",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp),
        )
        }

        MediaRowMenu(
            expanded = menuState.expanded,
            pressOffset = menuState.pressOffset,
            onDismiss = { menuState.dismiss() },
            onRemove = null,
            onDelete = onDelete,
            onRename = onRename,
        )
    }
}

@Composable
private fun ResumeHint(uri: String) {
    val positions = App.get().positions
    val ms = positions.get(uri)
    if (ms > 1000) {
        Text(
            text = "Resume at ${formatTime(ms)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

@Composable
private fun EmptyFolder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "No media files in this folder",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun formatTime(ms: Long): String {
    val totalSeconds = ms / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Walks the root tree uri along [childPath] to resolve the current folder. */
internal fun resolveFolder(
    context: android.content.Context,
    screen: BrowseTarget,
): DocumentFile? {
    var doc = DocumentFile.fromTreeUri(context, Uri.parse(screen.rootUri)) ?: return null
    for (name in screen.childPath) {
        doc = doc.findFile(name) ?: return null
    }
    return doc
}
