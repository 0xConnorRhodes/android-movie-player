package com.connor.movieplayer.ui

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.text.KeyboardOptions
import com.connor.movieplayer.App
import com.connor.movieplayer.data.BrowseItem
import com.connor.movieplayer.data.FileRoots
import com.connor.movieplayer.data.FolderCache
import com.connor.movieplayer.data.FolderListing
import com.connor.movieplayer.data.MediaSupport
import com.connor.movieplayer.data.PositionStore
import com.connor.movieplayer.downloads.DownloadLocation
import com.connor.movieplayer.downloads.LibraryEntry
import com.connor.movieplayer.downloads.SafFiles
import com.connor.movieplayer.downloads.formatSize
import com.connor.movieplayer.downloads.mergeFolder
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    isActive: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val positions = remember { App.get().positions }
    val cache = remember { App.get().folderCache }
    val cacheKey = remember(screen) {
        FolderCache.key(screen.rootUri, screen.childPath)
    }

    var refreshKey by remember { mutableStateOf(0) }
    var folderRef by remember { mutableStateOf<DocumentFile?>(null) }

    // Downloads-only library: the folder always shows the unified
    // list (local files merged with the cached server catalog).
    val app = App.get()
    val catalogItems by app.catalog.items.collectAsState()
    val downloadRecords by app.downloads.records.collectAsState()
    val online by app.network.online.collectAsState()
    val catalogRefreshing by app.catalog.refreshing.collectAsState()
    val localRevision by app.catalog.localRevision.collectAsState()
    val starredFolders by app.starredFolders.stars.collectAsState()
    var localRelpaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var cardItems by remember { mutableStateOf<List<BrowseItem>>(emptyList()) }
    var freeBytes by remember { mutableStateOf(-1L) }
    LaunchedEffect(localRevision, refreshKey) {
        val root = screen.rootUri
        val roots = listOfNotNull(root, DownloadLocation.cardRoot(context)).distinct()
        val (paths, free) = withContext(Dispatchers.IO) {
            SafFiles.localMediaRelpathsAll(context, roots) to
                SafFiles.freeBytes(context, root)
        }
        localRelpaths = paths
        freeBytes = free
    }
    // Card downloads sit outside the granted tree, so the folder scan
    // never sees them; this per-folder walk lets rows render and play
    // from their relpaths in the card dir instead.
    LaunchedEffect(screen, localRevision, refreshKey) {
        val cardRoot = DownloadLocation.cardRoot(context) ?: return@LaunchedEffect
        val prefix = if (screen.childPath.isEmpty()) {
            ""
        } else {
            screen.childPath.joinToString("/") + "/"
        }
        cardItems = withContext(Dispatchers.IO) {
            runCatching { SafFiles.walkMedia(context, cardRoot) }
                .getOrDefault(emptyMap())
                .filterKeys {
                    it.startsWith(prefix) &&
                        !it.substring(prefix.length).contains('/')
                }
                .map { (relpath, f) ->
                    BrowseItem.Media(
                        name = relpath.substringAfterLast('/'),
                        uri = f.uri,
                        isVideo = MediaSupport.isVideo(relpath),
                        size = f.size,
                        lastModified = f.lastModified,
                    )
                }
        }
    }
    LaunchedEffect(localRevision) {
        if (localRevision > 0) refreshKey++
    }

    // Cache-first: the last known listing renders on the first frame —
    // including a cold start, since the cache is persisted — and the
    // background refresh below swaps it only when the disk actually
    // changed. Null (spinner) only for a folder never scanned before.
    var listing by remember(screen) {
        mutableStateOf<List<BrowseItem>?>(cache.peek(cacheKey))
    }
    // Raw system error from the last full scan (file-path roots): shown in
    // place of the bare empty-folder message so a failing folder is never
    // indistinguishable from an empty one.
    var listingError by remember(screen) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    // The pager keeps this page composed off-screen, so composition
    // alone does not notice the user entering the Folders tab: watch
    // the inactive -> active edge and refresh then.
    var wasActive by remember { mutableStateOf(isActive) }
    LaunchedEffect(isActive) {
        if (isActive && !wasActive) refreshKey++
        wasActive = isActive
    }
    // Returning to the foreground with this section composed refreshes
    // too. The resume that follows first composition is skipped: the
    // entry refresh already covers it.
    var firstResume by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        if (firstResume) firstResume = false else refreshKey++
        onPauseOrDispose { }
    }

    LaunchedEffect(screen, refreshKey) {
        val started = android.os.SystemClock.elapsedRealtime()
        val result = withContext(Dispatchers.IO) {
            refreshFolderListing(context, screen, cache, cacheKey)
        }
        folderRef = result.doc
        if (result.scanned) {
            App.get().telemetry.event(
                "folder_open",
                mapOf(
                    "folder" to screen.displayName,
                    "path" to screen.childPath.joinToString("/"),
                    "resolved" to (result.doc != null),
                    "childCount" to (result.items?.size ?: 0),
                    "ms" to (android.os.SystemClock.elapsedRealtime() - started),
                ),
            )
        }
        App.get().telemetry.event(
            "folder_refresh",
            mapOf(
                "folder" to screen.displayName,
                "path" to screen.childPath.joinToString("/"),
                "scanned" to result.scanned,
                "changed" to result.changed,
                "childCount" to (result.items?.size ?: -1),
            ),
        )
        android.util.Log.i(
            "FolderRefresh",
            "path=${screen.childPath.joinToString("/")} " +
                "scanned=${result.scanned} changed=${result.changed}",
        )
        val items = result.items
        listingError = if (result.scanned) result.error else listingError
        if (items != null && items != listing) listing = items
        if (items != null) {
            // After the list is up, never before it: a probe per positioned video.
            val converted = withContext(Dispatchers.IO) { finishPlayedOut(positions, items) }
            if (converted > 0) {
                App.get().telemetry.event(
                    "legacy_finished",
                    mapOf(
                        "folder" to screen.displayName,
                        "path" to screen.childPath.joinToString("/"),
                        "count" to converted,
                    ),
                )
            }
        }
        // Folder-open reconcile (background): adopt newer server state for
        // this folder's files so rows show it without opening each one. Runs
        // after the list is already on screen and pulls only — sync off,
        // offline, or a fetch failure leaves the rows exactly as they are.
        // Rows re-render from PositionStore as adoptions land.
        if (!items.isNullOrEmpty()) {
            App.get().sync.reconcileFolderUris(
                items.filterIsInstance<BrowseItem.Media>().map { it.uri }
            )
        }
    }

    var pendingDeleteEverywhere by remember {
        mutableStateOf<LibraryEntry.Media?>(null)
    }
    var pendingDeleteFolderEverywhere by remember { mutableStateOf<String?>(null) }

    val unifiedEntries: List<LibraryEntry> = mergeFolder(
        childPath = screen.childPath,
        // Card rows first: mergeFolder keys by name and later entries
        // win, so a folder scan hit (the library-root copy) keeps
        // precedence over the card copy of the same video.
        local = cardItems + listing.orEmpty(),
        catalog = catalogItems,
        downloads = downloadRecords.associateBy { it.relpath },
        localRelpaths = localRelpaths,
        waitingForWifi = { app.downloads.waitingForWifi(it) },
    )

    // Watched-state for catalog rows without a local file: after each
    // folder or catalog refresh, fetch the playback records for this
    // folder's undownloaded catalog entries and mark the finished ones
    // in RemoteWatchStore; the rows re-render as marks land. Pull-only,
    // best-effort — offline or sync-off leaves the rows as they are.
    // The catalog-refresh edge drives the key because a refresh that
    // returns identical items must still re-check watched state.
    var catalogRevision by remember { mutableStateOf(0) }
    LaunchedEffect(catalogRefreshing) {
        if (!catalogRefreshing) catalogRevision++
    }
    LaunchedEffect(screen, refreshKey, catalogRevision, localRelpaths) {
        val prefix = if (screen.childPath.isEmpty()) {
            ""
        } else {
            screen.childPath.joinToString("/") + "/"
        }
        val targets = catalogItems
            .filter { it.relpath.startsWith(prefix) && it.relpath !in localRelpaths }
            .map { it.relpath }
        if (targets.isNotEmpty()) {
            App.get().sync.reconcileCatalogRelpaths(targets)
        }
    }

    fun downloadOne(relpath: String, now: Boolean = false) {
        val message = enqueueDownload(relpath, now)
        if (message != null) {
            scope.launch { snackbarHostState.showSnackbar(message) }
        }
    }

    fun downloadFolder(folderName: String) {
        val prefix = (screen.childPath + folderName).joinToString("/") + "/"
        val targets = catalogItems.filter {
            it.relpath.startsWith(prefix) && it.relpath !in localRelpaths
        }
        var blocked: String? = null
        for (item in targets) {
            val message = enqueueDownload(item.relpath)
            if (message != null && blocked == null) blocked = message
        }
        scope.launch {
            snackbarHostState.showSnackbar(
                blocked ?: "Queued ${targets.size} downloads"
            )
        }
    }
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
            if (freeBytes >= 0 || !online || listingError != null) {
                Text(
                    text = listOfNotNull(
                        if (freeBytes >= 0) {
                            "${formatSize(freeBytes)} free on this device"
                        } else null,
                        if (!online) "Offline" else null,
                        listingError,
                    ).joinToString("  •  "),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (listingError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            UnifiedFolderList(
                entries = unifiedEntries,
                positions = positions,
                online = online,
                refreshing = catalogRefreshing,
                listState = listState,
                selectedKeys = selectedNames,
                childPath = screen.childPath,
                modifier = Modifier.weight(1f),
                starredFolders = starredFolders,
                onToggleFolderStar = { app.starredFolders.toggle(it) },
                onRefresh = {
                    refreshKey++
                    scope.launch { app.catalog.refresh() }
                },
                onOpenSubfolder = onOpenSubfolder,
                onPlayFile = onPlayFile,
                onToggleSelect = { key ->
                    selectedNames = toggleSelected(selectedNames, key)
                },
                onDownload = { relpath -> downloadOne(relpath) },
                onDownloadNow = { relpath -> downloadOne(relpath, now = true) },
                onDownloadFolder = { name -> downloadFolder(name) },
                onRename = { name ->
                    pendingRename = RenameTarget(name, isFile = true)
                },
                onRenameFolder = { name ->
                    pendingRename = RenameTarget(name, isFile = false)
                },
                onDeleteEverywhere = { entry ->
                    pendingDeleteEverywhere = entry
                },
                onDeleteFolderEverywhere = { name ->
                    pendingDeleteFolderEverywhere = name
                },
            )

            // Bulk bar takes the bottom slot of this content area, which
            // the host Scaffold places above the now-playing bar and the
            // bottom navigation, so it never overlaps or is hidden by them.
            BulkActionBar(
                count = selectedNames.size,
                onDelete = { pendingBulkDelete = true },
                onClear = { selectedNames = emptySet() },
                onDownload = {
                    var blocked: String? = null
                    for (relpath in selectedNames) {
                        val message = enqueueDownload(relpath)
                        if (message != null && blocked == null) {
                            blocked = message
                        }
                    }
                    selectedNames = emptySet()
                    if (blocked != null) {
                        scope.launch {
                            snackbarHostState.showSnackbar(blocked)
                        }
                    }
                },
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
            text = {
                Text(
                    "This deletes these videos everywhere: the server " +
                        "copy and the copy on every device."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = selectedNames.toList()
                        pendingBulkDelete = false
                        scope.launch {
                            var failure: String? = null
                            for (relpath in targets) {
                                val error = runCatching {
                                    app.catalog.deleteEverywhere(relpath)
                                }.exceptionOrNull()
                                if (error != null && failure == null) {
                                    failure = error.toString()
                                }
                            }
                            selectedNames = emptySet()
                            refreshKey++
                            if (failure != null) {
                                snackbarHostState.showSnackbar(failure)
                            }
                        }
                    }
                ) { Text("Delete everywhere") }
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

    pendingDeleteEverywhere?.let { entry ->
        DeleteEverywhereDialog(
            name = entry.name,
            onDismiss = { pendingDeleteEverywhere = null },
            onConfirm = {
                scope.launch {
                    val error = runCatching {
                        app.catalog.deleteEverywhere(entry.relpath)
                    }.exceptionOrNull()
                    refreshKey++
                    if (error != null) {
                        snackbarHostState.showSnackbar(error.toString())
                    }
                }
            },
        )
    }

    pendingDeleteFolderEverywhere?.let { folderName ->
        val prefix = (screen.childPath + folderName).joinToString("/") + "/"
        val targets = catalogItems.filter { it.relpath.startsWith(prefix) }
        DeleteEverywhereDialog(
            name = folderName,
            count = targets.size.coerceAtLeast(1),
            onDismiss = { pendingDeleteFolderEverywhere = null },
            onConfirm = {
                scope.launch {
                    var failure: String? = null
                    for (item in targets) {
                        val error = runCatching {
                            app.catalog.deleteEverywhere(item.relpath)
                        }.exceptionOrNull()
                        if (error != null && failure == null) {
                            failure = error.toString()
                        }
                    }
                    withContext(Dispatchers.IO) {
                        folderRef?.findFile(folderName)?.delete()
                    }
                    refreshKey++
                    if (failure != null) {
                        snackbarHostState.showSnackbar(failure)
                    }
                }
            },
        )
    }
}

/** A folder/file row queued for the rename dialog, with what it is. */
private data class RenameTarget(val name: String, val isFile: Boolean)

/**
 * Builds before the finished marker stored the duration itself as the
 * position when a video ended, so those videos sit in the list as
 * "Resume at <end>" and play nothing. A stored position at the end of
 * its file means finished: convert it. The duration comes from the store
 * when the player reported it, else from one probe of the file (cached), so
 * only videos holding a position are ever probed. Returns how many converted.
 */
internal suspend fun finishPlayedOut(
    positions: PositionStore,
    items: List<BrowseItem>,
    probeDurationMs: (String) -> Long? = ::probeDurationMs,
): Int {
    var converted = 0
    for (item in items) {
        coroutineContext.ensureActive()
        if (item !is BrowseItem.Media) continue
        val pos = positions.get(item.uri)
        if (pos <= PositionStore.RESUME_MIN_MS) continue
        val dur = positions.duration(item.uri).takeIf { it > 0 }
            ?: probeDurationMs(item.uri)?.also { positions.setDuration(item.uri, it) }
            ?: continue
        if (PositionStore.isAtEnd(pos, dur)) {
            positions.markFinished(item.uri)
            converted++
        }
    }
    return converted
}

/** File duration in ms via MediaMetadataRetriever, or null when it cannot be read. */
private fun probeDurationMs(uri: String): Long? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(App.get(), Uri.parse(uri))
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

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

/** Outcome of one folder refresh; see [refreshFolderListing]. */
internal data class FolderRefreshResult(
    val doc: DocumentFile?,
    val items: List<BrowseItem>?,
    /** True when the full listing ran; false when the cached listing
     *  was proven current by the cheap stamp check. */
    val scanned: Boolean,
    /** True when the resulting listing differs from the cached one. */
    val changed: Boolean,
    /** Raw system error when the folder could not be read (file-path
     *  roots only; SAF listings fail as empty, as before). */
    val error: String? = null,
)

/**
 * One refresh of [screen]'s folder, on the caller's IO context. The
 * cheap check comes first: one stamp query against the cached stamps.
 * Unchanged stamps mean the cached listing is still exact, so it is
 * returned without the full listing (whose per-subfolder emptiness
 * probes are the expensive part). Changed (or unprovable) stamps run
 * the full listing and re-cache it with stamps taken after the scan,
 * so a change landing mid-scan is caught by the next refresh instead
 * of being stamped over.
 */
internal fun refreshFolderListing(
    context: android.content.Context,
    screen: BrowseTarget,
    cache: FolderCache,
    key: String,
): FolderRefreshResult {
    val doc = resolveFolder(context, screen)
        ?: return FolderRefreshResult(
            doc = null,
            items = emptyList(),
            scanned = true,
            changed = true,
        )
    val treeUri = Uri.parse(screen.rootUri)
    val cached = cache.entry(key)
    val stamps = runCatching {
        FolderListing.childStamps(context, treeUri, doc)
    }.getOrNull()
    if (cached != null && !FolderCache.shouldScan(cached.stamps, stamps)) {
        return FolderRefreshResult(doc, cached.items, scanned = false, changed = false)
    }
    val fileResult = FileRoots.pathOf(doc.uri)
        ?.let { FolderListing.listFile(File(it)) }
    val items = fileResult?.items ?: runCatching {
        FolderListing.list(context, treeUri, doc)
    }.getOrDefault(emptyList())
    val after = runCatching {
        FolderListing.childStamps(context, treeUri, doc)
    }.getOrNull()
    cache.put(key, FolderCache.Entry(items, after ?: stamps))
    return FolderRefreshResult(
        doc = doc,
        items = items,
        scanned = true,
        changed = cached == null || cached.items != items,
        error = fileResult?.error,
    )
}

/** Walks the root tree uri along [childPath] to resolve the current folder. */
internal fun resolveFolder(
    context: android.content.Context,
    screen: BrowseTarget,
): DocumentFile? {
    val root = Uri.parse(screen.rootUri)
    val rootPath = FileRoots.pathOf(root)
    var doc = if (rootPath != null) {
        DocumentFile.fromFile(File(rootPath))
    } else {
        DocumentFile.fromTreeUri(context, root) ?: return null
    }
    for (name in screen.childPath) {
        doc = doc.findFile(name) ?: return null
    }
    return doc
}

/**
 * The unified folder list: local files merged with the cached
 * catalog, pull-to-refresh for a catalog refresh. Browsing and
 * playing downloaded videos never wait on the network.
 */

/** A folder's star key: its relpath under the library root, the same
 *  path shape the catalog keys videos by. Root folders have no prefix. */
internal fun folderStarKey(childPath: List<String>, folderName: String): String =
    (childPath + folderName).joinToString("/")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnifiedFolderList(
    entries: List<LibraryEntry>,
    positions: PositionStore,
    online: Boolean,
    refreshing: Boolean,
    listState: androidx.compose.foundation.lazy.LazyListState,
    selectedKeys: Set<String>,
    childPath: List<String>,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit,
    onOpenSubfolder: (name: String) -> Unit,
    onPlayFile: (uri: String, title: String) -> Unit,
    onToggleSelect: (key: String) -> Unit,
    onDownload: (relpath: String) -> Unit,
    onDownloadNow: (relpath: String) -> Unit,
    onDownloadFolder: (name: String) -> Unit,
    onRename: (name: String) -> Unit,
    onRenameFolder: (name: String) -> Unit,
    onDeleteEverywhere: (entry: LibraryEntry.Media) -> Unit,
    onDeleteFolderEverywhere: (name: String) -> Unit,
    starredFolders: Set<String>,
    onToggleFolderStar: (folderRelpath: String) -> Unit,
) {
    val app = App.get()
    val scope = rememberCoroutineScope()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        modifier = modifier,
    ) {
        if (entries.isEmpty()) {
            EmptyFolder(Modifier.fillMaxSize())
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(entries, key = { entry ->
                    when (entry) {
                        is LibraryEntry.Dir -> "dir:" + entry.name
                        is LibraryEntry.Media -> "media:" + entry.relpath
                    }
                }) { entry ->
                    when (entry) {
                        is LibraryEntry.Dir -> UnifiedDirRow(
                            entry = entry,
                            starred = starredFolders.contains(folderStarKey(childPath, entry.name)),
                            onToggleStar = {
                                onToggleFolderStar(folderStarKey(childPath, entry.name))
                            },
                            onClick = { onOpenSubfolder(entry.name) },
                            onDownloadAll = { onDownloadFolder(entry.name) },
                            onRename = { onRenameFolder(entry.name) },
                            onDelete = {
                                onDeleteFolderEverywhere(entry.name)
                            },
                        )
                        is LibraryEntry.Media -> UnifiedMediaRow(
                            entry = entry,
                            positions = positions,
                            remoteWatch = app.remoteWatch,
                            online = online,
                            onMarkPlayed = entry.localUri?.let { u ->
                                {
                                    scope.launch { markPlayed(positions, app.sync, u) }
                                }
                            },
                            isSelected = entry.relpath in selectedKeys,
                            selectionActive = selectedKeys.isNotEmpty(),
                            onIconClick = { onToggleSelect(entry.relpath) },
                            onClick = {
                                when {
                                    selectedKeys.isNotEmpty() ->
                                        onToggleSelect(entry.relpath)
                                    entry.localUri != null ->
                                        onPlayFile(entry.localUri, entry.name)
                                    else -> onDownload(entry.relpath)
                                }
                            },
                            onDownload = { onDownload(entry.relpath) },
                            onDownloadNow = { onDownloadNow(entry.relpath) },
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
                            onRename = { onRename(entry.name) },
                            onDelete = { onDeleteEverywhere(entry) },
                        )
                    }
                }
            }
        }
    }
}
