package com.connor.movieplayer.ui

import android.net.Uri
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
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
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
                                    onLongClick = { pendingDelete = item.name },
                                )
                                is BrowseItem.Media -> FileRow(
                                    item = item,
                                    onClick = { onPlayFile(item.uri, item.name) },
                                    onLongClick = { pendingDelete = item.name },
                                )
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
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
    onLongClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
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
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    item: BrowseItem.Media,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (item.isVideo) Icons.Filled.VideoFile else Icons.Filled.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
