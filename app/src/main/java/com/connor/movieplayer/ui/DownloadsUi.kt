package com.connor.movieplayer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.connor.movieplayer.App
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.data.RemoteWatchStore
import com.connor.movieplayer.downloads.DownloadRecord
import com.connor.movieplayer.downloads.DownloadState
import com.connor.movieplayer.downloads.DownloadStatus
import com.connor.movieplayer.downloads.EnqueueResult
import com.connor.movieplayer.downloads.LibraryEntry
import com.connor.movieplayer.downloads.SafFiles
import com.connor.movieplayer.downloads.formatSize
import com.connor.movieplayer.ui.theme.starOrange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Unified-library rows and the Downloads and Search screens. The
 * library is always the full catalog merged with local files;
 * undownloaded rows keep the downloaded row
 * layout (thumbnail, name, meta line) plus the download mark, so
 * the library reads as one list.
 */

/** Queue a catalog video, returning a user-facing message or null. */
fun enqueueDownload(relpath: String, downloadNow: Boolean = false): String? {
    val app = App.get()
    val item = app.catalog.itemFor(relpath)
        ?: return "This video is no longer in the catalog."
    return when (val result = app.downloads.enqueue(item, downloadNow)) {
        is EnqueueResult.Queued -> null
        is EnqueueResult.AlreadyDownloaded -> null
        is EnqueueResult.Blocked -> result.message
    }
}

@Composable
private fun rememberThumbnail(relpath: String, enabled: Boolean): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, relpath, enabled) {
        value = if (enabled) App.get().catalog.thumbnail(relpath) else null
    }
    return bitmap
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UnifiedDirRow(
    entry: LibraryEntry.Dir,
    starred: Boolean,
    onToggleStar: () -> Unit,
    onClick: () -> Unit,
    onDownloadAll: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val menuState = rememberLongPressMenuState()
    // An empty folder reads as used up: translucent icon, dimmed name —
    // the same treatment an empty folder had before downloads were the
    // only mode.
    val empty = entry.isEmpty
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
                tint = if (empty) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(40.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (empty) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                    } else {
                        Color.Unspecified
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.totalCount > 0) {
                    Text(
                        text = "${entry.downloadedCount} of ${entry.totalCount} " +
                            "downloaded, ${formatSize(entry.totalSize)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // The star sits right-justified, left of any trailing action.
            if (starred) FolderStar()
            if (entry.totalCount > entry.downloadedCount) {
                IconButton(onClick = onDownloadAll) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = "Download all in ${entry.name}",
                    )
                }
            }
        }
        MediaRowMenu(
            expanded = menuState.expanded,
            pressOffset = menuState.pressOffset,
            onDismiss = { menuState.dismiss() },
            onRemove = null,
            onDelete = onDelete,
            onRename = onRename,
            deleteLabel = "Delete folder everywhere",
            extraItems = {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (starred) "Unstar folder" else "Star folder",
                            color = starOrange(),
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (starred) Icons.Filled.Star else Icons.Filled.StarOutline,
                            contentDescription = null,
                            tint = starOrange(),
                        )
                    },
                    onClick = {
                        menuState.dismiss()
                        onToggleStar()
                    },
                )
                if (entry.totalCount > entry.downloadedCount) {
                    DropdownMenuItem(
                        text = { Text("Download all") },
                        leadingIcon = {
                            Icon(Icons.Filled.Download, contentDescription = null)
                        },
                        onClick = {
                            menuState.dismiss()
                            onDownloadAll()
                        },
                    )
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UnifiedMediaRow(
    entry: LibraryEntry.Media,
    positions: PositionStore,
    remoteWatch: RemoteWatchStore,
    online: Boolean,
    isSelected: Boolean = false,
    selectionActive: Boolean = false,
    onIconClick: () -> Unit = {},
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onDownloadNow: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancelDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
    onRename: (() -> Unit)? = null,
    onDelete: () -> Unit,
) {
    val menuState = rememberLongPressMenuState()
    val watch = rememberUnifiedWatchState(positions, remoteWatch, entry)
    val thumbnail = rememberThumbnail(
        entry.relpath,
        // The catalog thumbnail belongs to the video, not to where the
        // bytes live: downloaded rows keep showing it. The generic icon
        // stays the fallback for entries without catalog art and for
        // cache misses while offline.
        enabled = entry.hasThumbnail,
    )
    // Watched: the finished flag, wherever it came from — this device's
    // playback (downloaded rows read PositionStore) or the synced playback
    // records (rows without a local file read RemoteWatchStore). Same dim
    // for both, and a selected row is being acted on so it keeps full
    // strength.
    val dim = watch.finished && !isSelected
    // A selected row is being acted on, so it keeps full strength. The
    // used-up row reads as one: dimmed thumbnail, name, meta line, and
    // play affordance, matching the empty-folder treatment.
    val dimRow = if (dim) Modifier.alpha(0.5f) else Modifier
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
                modifier = dimRow
                    .size(width = 64.dp, height = 40.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                    .combinedClickable(
                        onClick = onIconClick,
                        onLongClick = { menuState.open() },
                    )
                    .semantics {
                        contentDescription =
                            if (isSelected) "Deselect ${entry.name}"
                            else "Select ${entry.name}"
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isSelected -> Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                    thumbnail != null -> Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> Icon(
                        imageVector = if (entry.isVideo) {
                            Icons.Filled.VideoFile
                        } else {
                            Icons.Filled.MusicNote
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = if (dim) Modifier.alpha(0.62f) else Modifier,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metaLine(entry, watch.resumeMs, online),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        entry.state == DownloadState.FAILED -> MaterialTheme.colorScheme.error
                        dim -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.state == DownloadState.DOWNLOADING ||
                    entry.state == DownloadState.QUEUED ||
                    entry.state == DownloadState.PAUSED
                ) {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { entry.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            when (entry.state) {
                DownloadState.DOWNLOADED -> Icon(
                    Icons.Filled.PlayCircle,
                    contentDescription = "Play",
                    tint = MaterialTheme.colorScheme.primary
                        .copy(alpha = if (dim) 0.5f else 1f),
                    modifier = Modifier.padding(start = 8.dp),
                )
                DownloadState.UNDOWNLOADED -> IconButton(onClick = onDownload) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = "Download ${entry.name}",
                    )
                }
                DownloadState.WAITING_WIFI -> IconButton(onClick = onDownloadNow) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = "Download now",
                    )
                }
                DownloadState.DOWNLOADING -> IconButton(onClick = onPause) {
                    Icon(Icons.Filled.Pause, contentDescription = "Pause download")
                }
                DownloadState.PAUSED, DownloadState.FAILED ->
                    IconButton(onClick = onResume) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Resume download")
                    }
                DownloadState.QUEUED -> IconButton(onClick = onCancelDownload) {
                    Icon(Icons.Filled.Close, contentDescription = "Cancel download")
                }
            }
        }
        MediaRowMenu(
            expanded = menuState.expanded,
            pressOffset = menuState.pressOffset,
            onDismiss = { menuState.dismiss() },
            onRemove = null,
            onDelete = onDelete,
            onRename = if (entry.downloaded) onRename else null,
            deleteLabel = "Delete everywhere",
            extraItems = {
                when (entry.state) {
                    DownloadState.UNDOWNLOADED -> {
                        DropdownMenuItem(
                            text = { Text("Download") },
                            leadingIcon = {
                                Icon(Icons.Filled.Download, contentDescription = null)
                            },
                            onClick = { menuState.dismiss(); onDownload() },
                        )
                        DropdownMenuItem(
                            text = { Text("Download now") },
                            leadingIcon = {
                                Icon(Icons.Filled.Download, contentDescription = null)
                            },
                            onClick = { menuState.dismiss(); onDownloadNow() },
                        )
                    }
                    DownloadState.WAITING_WIFI -> DropdownMenuItem(
                        text = { Text("Download now") },
                        leadingIcon = {
                            Icon(Icons.Filled.Download, contentDescription = null)
                        },
                        onClick = { menuState.dismiss(); onDownloadNow() },
                    )
                    DownloadState.DOWNLOADING, DownloadState.QUEUED -> {
                        DropdownMenuItem(
                            text = { Text("Pause download") },
                            leadingIcon = {
                                Icon(Icons.Filled.Pause, contentDescription = null)
                            },
                            onClick = { menuState.dismiss(); onPause() },
                        )
                        DropdownMenuItem(
                            text = { Text("Cancel download") },
                            leadingIcon = {
                                Icon(Icons.Filled.Close, contentDescription = null)
                            },
                            onClick = { menuState.dismiss(); onCancelDownload() },
                        )
                    }
                    DownloadState.PAUSED, DownloadState.FAILED -> {
                        DropdownMenuItem(
                            text = { Text("Resume download") },
                            leadingIcon = {
                                Icon(Icons.Filled.Refresh, contentDescription = null)
                            },
                            onClick = { menuState.dismiss(); onResume() },
                        )
                        DropdownMenuItem(
                            text = { Text("Cancel download") },
                            leadingIcon = {
                                Icon(Icons.Filled.Close, contentDescription = null)
                            },
                            onClick = { menuState.dismiss(); onCancelDownload() },
                        )
                    }
                    DownloadState.DOWNLOADED -> DropdownMenuItem(
                        text = { Text("Remove download") },
                        leadingIcon = {
                            Icon(Icons.Filled.Delete, contentDescription = null)
                        },
                        onClick = { menuState.dismiss(); onRemoveDownload() },
                    )
                }
            },
        )
    }
}

private class UnifiedWatch(val finished: Boolean, val resumeMs: Long)

/** The estate's starred-row star: filled, orange, right-justified, indicator
 *  only — starring and unstarring go through the long-press menu. */
@Composable
fun FolderStar(modifier: Modifier = Modifier) {
    Icon(
        Icons.Filled.Star,
        contentDescription = "Starred",
        tint = starOrange(),
        modifier = modifier
            .padding(horizontal = 8.dp)
            .size(22.dp),
    )
}

@Composable
private fun rememberUnifiedWatchState(
    positions: PositionStore,
    remoteWatch: RemoteWatchStore,
    entry: LibraryEntry.Media,
): UnifiedWatch {
    val revision by positions.changes.collectAsState()
    val remoteRevision by remoteWatch.changes.collectAsState()
    return remember(revision, remoteRevision, entry.relpath, entry.localUri) {
        if (entry.localUri != null) {
            UnifiedWatch(positions.isFinished(entry.localUri), positions.get(entry.localUri))
        } else {
            // Not on this device: watched is whatever the synced playback
            // records say for this relpath (PlaybackSync reconciles them in).
            UnifiedWatch(remoteWatch.isFinished(entry.relpath), 0L)
        }
    }
}

private fun metaLine(
    entry: LibraryEntry.Media,
    resumeMs: Long,
    online: Boolean,
): String {
    val parts = ArrayList<String>()
    if (entry.durationMs > 0) parts += formatTime(entry.durationMs)
    if (entry.size > 0) parts += formatSize(entry.size)
    when (entry.state) {
        DownloadState.DOWNLOADED -> {
            if (resumeMs > PositionStore.RESUME_MIN_MS) {
                parts += "Resume at ${formatTime(resumeMs)}"
            }
        }
        DownloadState.UNDOWNLOADED ->
            parts += if (online) "Not downloaded" else "Unavailable offline"
        DownloadState.QUEUED -> parts += "Queued"
        DownloadState.DOWNLOADING ->
            parts += "Downloading ${(entry.progress * 100).toInt()}%"
        DownloadState.WAITING_WIFI -> parts += "Waiting for Wi-Fi"
        DownloadState.PAUSED ->
            parts += "Paused at ${(entry.progress * 100).toInt()}%"
        DownloadState.FAILED -> parts += entry.error ?: "Download failed"
    }
    return parts.joinToString("  •  ")
}

/** Confirm dialog for Delete everywhere (single confirmation, no
 *  local-only option). */
@Composable
fun DeleteEverywhereDialog(
    name: String,
    count: Int = 1,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (count == 1) "Delete \"$name\"?" else "Delete $count videos?")
        },
        text = {
            Text(
                "This deletes " +
                    (if (count == 1) "the video" else "these videos") +
                    " everywhere: the server copy and the copy on every device."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text("Delete everywhere") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val app = App.get()
    val records by app.downloads.records.collectAsState()
    val online by app.network.online.collectAsState()
    val unmetered by app.network.unmetered.collectAsState()
    val context = LocalContext.current
    var freeBytes by remember { mutableStateOf(-1L) }
    LaunchedEffect(records.size) {
        freeBytes = withContext(Dispatchers.IO) {
            app.library.roots().firstOrNull()
                ?.let { SafFiles.freeBytes(context, it) } ?: -1L
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Downloads") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (freeBytes >= 0) {
                Text(
                    "${formatSize(freeBytes)} free on this device",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (records.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No downloads queued",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(records, key = { it.relpath }) { record ->
                        DownloadRow(
                            record = record,
                            waitingForWifi = app.downloads.waitingForWifi(record),
                            online = online,
                            unmetered = unmetered,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(
    record: DownloadRecord,
    waitingForWifi: Boolean,
    online: Boolean,
    unmetered: Boolean,
) {
    val app = App.get()
    val progress = if (record.size > 0) {
        (record.bytesDone.toFloat() / record.size).coerceIn(0f, 1f)
    } else 0f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                record.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = when {
                    record.status == DownloadStatus.FAILED ->
                        record.error ?: "Download failed"
                    waitingForWifi -> "Waiting for Wi-Fi"
                    record.status == DownloadStatus.DOWNLOADING ->
                        "Downloading ${formatSize(record.bytesDone)} of " +
                            formatSize(record.size)
                    record.status == DownloadStatus.PAUSED ->
                        "Paused at ${formatSize(record.bytesDone)} of " +
                            formatSize(record.size)
                    !online -> "Queued, offline"
                    else -> "Queued, ${formatSize(record.size)}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (record.status == DownloadStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.width(8.dp))
        when (record.status) {
            DownloadStatus.DOWNLOADING -> IconButton(
                onClick = { app.downloads.pause(record.relpath) }
            ) { Icon(Icons.Filled.Pause, contentDescription = "Pause") }
            DownloadStatus.QUEUED -> {
                if (waitingForWifi) {
                    TextButton(
                        onClick = { app.downloads.downloadNow(record.relpath) }
                    ) { Text("Download now") }
                }
                IconButton(onClick = { app.downloads.pause(record.relpath) }) {
                    Icon(Icons.Filled.Pause, contentDescription = "Pause")
                }
            }
            DownloadStatus.PAUSED, DownloadStatus.FAILED -> IconButton(
                onClick = { app.downloads.resume(record.relpath) }
            ) { Icon(Icons.Filled.PlayArrow, contentDescription = "Resume") }
        }
        IconButton(onClick = { app.downloads.cancel(record.relpath) }) {
            Icon(Icons.Filled.Close, contentDescription = "Cancel download")
        }
    }
}

/**
 * Search across the unified library: catalog videos (downloaded and
 * not, marked as such) plus local files. Works offline from the
 * cached catalog; undownloaded results are marked unavailable then.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onPlay: (uri: String, title: String) -> Unit,
) {
    val app = App.get()
    var query by remember { mutableStateOf("") }
    // Focus the field and raise the keyboard as soon as the screen opens:
    // a search screen whose field ignores typed input until it is tapped
    // is two taps where one should be.
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val catalog by app.catalog.items.collectAsState()
    val records by app.downloads.records.collectAsState()
    val online by app.network.online.collectAsState()
    val localRevision by app.catalog.localRevision.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var deleteFor by remember { mutableStateOf<LibraryEntry.Media?>(null) }

    val localByRelpath by produceState<Map<String, String>>(
        emptyMap(), localRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            val root = app.library.roots().firstOrNull()
            if (root == null) emptyMap()
            else SafFiles.walkFiles(context, root)
                .filterKeys {
                    com.connor.movieplayer.data.MediaSupport.isMedia(it)
                }
                .mapValues { it.value.toString() }
        }
    }

    val results = remember(query, catalog, records, localByRelpath) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) emptyList()
        else {
            val byRelpath = records.associateBy { it.relpath }
            val fromCatalog = catalog
                .filter { it.relpath.lowercase().contains(q) }
                .map { item ->
                    val record = byRelpath[item.relpath]
                    val localUri = localByRelpath[item.relpath]
                    LibraryEntry.Media(
                        name = item.name,
                        relpath = item.relpath,
                        localUri = localUri,
                        isVideo = com.connor.movieplayer.data.MediaSupport
                            .isVideo(item.name),
                        size = item.size,
                        durationMs = item.durationMs,
                        state = when {
                            record?.status == DownloadStatus.DOWNLOADING ->
                                DownloadState.DOWNLOADING
                            record?.status == DownloadStatus.PAUSED ->
                                DownloadState.PAUSED
                            record?.status == DownloadStatus.FAILED ->
                                DownloadState.FAILED
                            record != null ->
                                if (app.downloads.waitingForWifi(record)) {
                                    DownloadState.WAITING_WIFI
                                } else DownloadState.QUEUED
                            localUri != null -> DownloadState.DOWNLOADED
                            else -> DownloadState.UNDOWNLOADED
                        },
                        progress = if (record != null && record.size > 0) {
                            (record.bytesDone.toFloat() / record.size)
                                .coerceIn(0f, 1f)
                        } else 0f,
                        hasThumbnail = item.hasThumbnail,
                        error = record?.error,
                    )
                }
            val catalogPaths = catalog.map { it.relpath }.toSet()
            val localOnly = localByRelpath.entries
                .filter { (relpath, _) ->
                    relpath !in catalogPaths &&
                        relpath.lowercase().contains(q)
                }
                .map { (relpath, uri) ->
                    LibraryEntry.Media(
                        name = relpath.substringAfterLast('/'),
                        relpath = relpath,
                        localUri = uri,
                        isVideo = com.connor.movieplayer.data.MediaSupport
                            .isVideo(relpath),
                        size = 0L,
                        durationMs = 0L,
                        state = DownloadState.DOWNLOADED,
                    )
                }
            (fromCatalog + localOnly).sortedBy { it.relpath.lowercase() }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Search") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search videos") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .focusRequester(searchFocus),
            )
            LaunchedEffect(Unit) {
                searchFocus.requestFocus()
                keyboard?.show()
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.relpath }) { entry ->
                    UnifiedMediaRow(
                        entry = entry,
                        positions = app.positions,
                        remoteWatch = app.remoteWatch,
                        online = online,
                        onClick = {
                            val uri = entry.localUri
                            if (uri != null) onPlay(uri, entry.name)
                            else message = enqueueDownload(entry.relpath)
                        },
                        onDownload = {
                            message = enqueueDownload(entry.relpath)
                        },
                        onDownloadNow = {
                            message = enqueueDownload(entry.relpath, true)
                        },
                        onPause = { app.downloads.pause(entry.relpath) },
                        onResume = { app.downloads.resume(entry.relpath) },
                        onCancelDownload = {
                            app.downloads.cancel(entry.relpath)
                        },
                        onRemoveDownload = {
                            scope.launch {
                                app.catalog.removeDownload(entry.relpath)
                            }
                        },
                        onDelete = { deleteFor = entry },
                    )
                }
            }
        }
    }

    deleteFor?.let { entry ->
        DeleteEverywhereDialog(
            name = entry.name,
            onDismiss = { deleteFor = null },
            onConfirm = {
                scope.launch {
                    message = runCatching {
                        app.catalog.deleteEverywhere(entry.relpath)
                        null
                    }.getOrElse { it.toString() }
                }
            },
        )
    }
}
