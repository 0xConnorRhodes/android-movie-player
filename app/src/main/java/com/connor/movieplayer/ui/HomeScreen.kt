package com.connor.movieplayer.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.connor.movieplayer.App
import com.connor.movieplayer.data.BrowseItem
import com.connor.movieplayer.data.FolderListing
import com.connor.movieplayer.data.RecentEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bottom-nav destinations, in display order. Drives both the pager and bar. */
private data class TabSpec(val label: String, val icon: ImageVector)
private val TABS = listOf(
    TabSpec("Recent", Icons.Filled.History),
    TabSpec("New", Icons.Filled.NewReleases),
    TabSpec("Folders", Icons.Filled.Folder),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onPlay: (uri: String, title: String) -> Unit,
    onShowPlayer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenFolderPicker: () -> Unit = {},
) {
    val pagerState = rememberPagerState(pageCount = { TABS.size })
    val scope = rememberCoroutineScope()
    val library = App.get().library
    // Bumped after a grant so the Folders page (and diagnostics) refresh.
    var rootsVersion by remember { mutableIntStateOf(0) }

    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            library.add(uri)
            rootsVersion++
            val uriStr = uri.toString()
            App.get().telemetry.event(
                "folder_grant",
                mapOf(
                    "uri" to uriStr,
                    "treeId" to treeIdOf(uriStr),
                ),
            )
        }
    }
    // Below 26 the system folder picker offers no storage roots, so the
    // add-folder entry points push the in-app browser instead.
    val addFolder: () -> Unit = {
        if (android.os.Build.VERSION.SDK_INT < 26) onOpenFolderPicker()
        else pickFolder.launch(null)
    }

    val roots = remember(rootsVersion) { library.roots() }
    // The browse target is the folder the user picked (the first granted
    // root). No default, no hardcoding: until something is granted the
    // empty states below offer the picker.
    val browseRoot = remember(roots) {
        roots.firstOrNull()?.let { BrowseTarget(it, rootDisplayName(it)) }
    }

    // Saveable so the open folder survives Home leaving composition (it's
    // unmounted while Player/Settings is on top) — backing out of the player
    // returns to the exact folder the user was browsing. Reset when the grant
    // changes.
    var folderChildPath by rememberSaveable(
        browseRoot?.rootUri,
        browseRoot?.rootName,
        stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) {
        mutableStateOf(browseRoot?.childPath.orEmpty())
    }

    val foldersPage = TABS.indexOfFirst { it.label == "Folders" }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Movie Player") },
                actions = {
                    if (App.get().settings.showUndownloadedState.value) {
                        IconButton(onClick = onOpenSearch) {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                        val activeDownloads = App.get().downloads.records
                            .collectAsState().value.count {
                                it.status ==
                                    com.connor.movieplayer.downloads
                                        .DownloadStatus.DOWNLOADING ||
                                    it.status ==
                                    com.connor.movieplayer.downloads
                                        .DownloadStatus.QUEUED
                            }
                        IconButton(onClick = onOpenDownloads) {
                            BadgedBox(
                                badge = {
                                    if (activeDownloads > 0) {
                                        Badge { Text("$activeDownloads") }
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "Downloads",
                                )
                            }
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Column {
                NowPlayingBar(
                    onClick = onShowPlayer,
                    onTogglePlay = { App.get().player.controller.value?.togglePlayPause() }
                )
                NavigationBar {
                    TABS.forEachIndexed { i, tab ->
                        NavigationBarItem(
                            selected = pagerState.currentPage == i,
                            onClick = { scope.launch { pagerState.animateScrollToPage(i) } },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            // Offer "add folder" while on the Folders page and nothing is
            // granted yet.
            if (pagerState.currentPage == foldersPage && browseRoot == null) {
                FloatingActionButton(onClick = addFolder) {
                    Icon(Icons.Filled.Add, contentDescription = "Add folder")
                }
            }
        }
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) { page ->
            when (page) {
                0 -> RecentsPage(
                    onPlay = onPlay,
                    onOpenFolders = {
                        scope.launch { pagerState.animateScrollToPage(foldersPage) }
                    }
                )
                1 -> NewPage(
                    target = browseRoot,
                    onAddFolder = addFolder,
                    onPlay = onPlay,
                )
                2 -> FoldersPage(
                    target = browseRoot,
                    childPath = folderChildPath,
                    onChildPathChange = { folderChildPath = it },
                    isActive = pagerState.currentPage == foldersPage,
                    onAddFolder = addFolder,
                    onPlay = onPlay,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentsPage(
    onPlay: (uri: String, title: String) -> Unit,
    onOpenFolders: () -> Unit
) {
    val recents = App.get().recents
    // Re-read whenever this page becomes visible (new plays may have happened).
    var refreshKey by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refreshKey++
        onPauseOrDispose { }
    }
    var list by remember { mutableStateOf<List<RecentEntry>>(emptyList()) }
    // Show cached local data immediately, then refresh from server in background.
    LaunchedEffect(refreshKey) {
        list = App.get().recentsRepo.loadLocal()
        list = App.get().recentsRepo.load()
    }

    var deleteFor by remember { mutableStateOf<RecentEntry?>(null) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    Box(Modifier.fillMaxSize()) {
        if (list.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(72.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text("Nothing played yet", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Pick a file from your Folders to start watching.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp)
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onOpenFolders) { Text("Browse folders") }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(list, key = { it.uri }) { entry ->
                    RecentRow(
                        entry = entry,
                        onClick = {
                            if (entry.downloaded) {
                                onPlay(entry.uri, entry.title)
                            } else {
                                val relpath = entry.relpath
                                val message = relpath?.let {
                                    enqueueDownload(it)
                                }
                                if (message != null) {
                                    scope.launch {
                                        snackbar.showSnackbar(message)
                                    }
                                }
                            }
                        },
                        onRemove = {
                            recents.remove(entry.uri)
                            refreshKey++
                        },
                        onDelete = { deleteFor = entry },
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    deleteFor?.let { entry ->
        val context = LocalContext.current
        DeleteFileDialog(
            name = entry.title,
            onDismiss = { deleteFor = null },
            onConfirm = {
                val target = entry
                scope.launch {
                    val relpath = target.relpath
                    if (!target.downloaded && relpath != null) {
                        // Delete means everywhere for catalog videos.
                        val error = runCatching {
                            App.get().catalog.deleteEverywhere(relpath)
                        }.exceptionOrNull()
                        if (error == null) {
                            recents.remove(target.uri)
                            refreshKey++
                        } else {
                            snackbar.showSnackbar(error.toString())
                        }
                    } else {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                DocumentFile.fromSingleUri(
                                    context, Uri.parse(target.uri)
                                )?.delete()
                            }.getOrDefault(false) == true
                        }
                        if (ok) {
                            recents.remove(target.uri)
                            App.get().positions.clear(target.uri)
                            refreshKey++
                        } else {
                            snackbar.showSnackbar(
                                "Could not delete. The folder may be " +
                                    "read-only. Re-add it via the + button."
                            )
                        }
                    }
                }
            },
        )
    }
}

/**
 * "New" tab: every media file under the granted root, recursively, ordered by
 * the filesystem mtime (the moment the file landed on the device via sync).
 * Newest at the top.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NewPage(
    target: BrowseTarget?,
    onAddFolder: () -> Unit,
    onPlay: (uri: String, title: String) -> Unit,
) {
    val context = LocalContext.current
    var refreshKey by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refreshKey++
        onPauseOrDispose { }
    }

    val result by produceState<List<BrowseItem.Media>?>(initialValue = null, target, refreshKey) {
        value = withContext(Dispatchers.IO) {
            // treeUri is the SAF grant (always a tree uri); root may be the
            // tree root or a descendant reached via childPath navigation.
            val treeUri = target?.let { android.net.Uri.parse(it.rootUri) }
            val doc = target?.let { resolveFolder(context, it) }
            // Guard the walk so a flaky SAF provider can never strand the tab
            // on the spinner — any failure (or a vanished folder) surfaces as
            // an empty list instead of a never-ending null.
            val media = runCatching {
                if (treeUri != null && doc != null)
                    FolderListing.listMediaRecursive(context, treeUri, doc)
                else null
            }.getOrDefault(null)
            media?.sortedByDescending { it.lastModified } ?: emptyList()
        }
    }

    val list = result
    var deleteFor by remember { mutableStateOf<BrowseItem.Media?>(null) }
    var selectedUris by remember(target?.rootUri) { mutableStateOf<Set<String>>(emptySet()) }
    var pendingBulkDelete by remember { mutableStateOf(false) }
    BackHandler(enabled = selectedUris.isNotEmpty()) { selectedUris = emptySet() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    Box(Modifier.fillMaxSize()) {
        when {
            target == null -> EmptyLibrary(Modifier.fillMaxSize(), onAdd = onAddFolder)
            list == null -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }

            list.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Filled.NewReleases,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(72.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text("No media files yet", style = MaterialTheme.typography.titleMedium)
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(list, key = { it.uri }) { media ->
                    NewRow(
                        media = media,
                        isSelected = media.uri in selectedUris,
                        onIconClick = { selectedUris = toggleSelected(selectedUris, media.uri) },
                        onClick = {
                            if (selectedUris.isNotEmpty()) {
                                selectedUris = toggleSelected(selectedUris, media.uri)
                            } else {
                                onPlay(media.uri, media.name)
                            }
                        },
                        onDelete = { deleteFor = media },
                    )
                }
            }
        }
        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        BulkActionBar(
            count = selectedUris.size,
            onDelete = { pendingBulkDelete = true },
            onClear = { selectedUris = emptySet() },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    if (pendingBulkDelete && selectedUris.isNotEmpty()) {
        val count = selectedUris.size
        AlertDialog(
            onDismissRequest = { pendingBulkDelete = false },
            title = { Text("Delete $count files?") },
            text = { Text("This permanently deletes $count files from storage.") },
            confirmButton = {
                TextButton(onClick = {
                    val targets = selectedUris.toList()
                    pendingBulkDelete = false
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            targets.count { uri ->
                                runCatching {
                                    DocumentFile.fromSingleUri(context, Uri.parse(uri))?.delete()
                                }.getOrDefault(false) == true
                            }
                        }
                        selectedUris = emptySet()
                        if (deleted > 0) refreshKey++ else snackbar.showSnackbar(
                            "Could not delete — folder may be read-only. Re-add it via the + button."
                        )
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkDelete = false }) { Text("Cancel") }
            },
        )
    }

    deleteFor?.let { media ->
        val context = LocalContext.current
        DeleteFileDialog(
            name = media.name,
            onDismiss = { deleteFor = null },
            onConfirm = {
                val target = media
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            DocumentFile.fromSingleUri(context, Uri.parse(target.uri))?.delete()
                        }.getOrDefault(false) == true
                    }
                    if (ok) {
                        refreshKey++
                    } else {
                        snackbar.showSnackbar(
                            "Could not delete — folder may be read-only. " +
                                "Re-add it via the + button."
                        )
                    }
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NewRow(
    media: BrowseItem.Media,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    isSelected: Boolean = false,
    onIconClick: () -> Unit = {},
) {
    val menuState = rememberLongPressMenuState()
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else androidx.compose.ui.graphics.Color.Transparent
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
                        if (isSelected) "Deselect ${media.name}" else "Select ${media.name}"
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when {
                    isSelected -> Icons.Filled.Check
                    media.isVideo -> Icons.Filled.VideoFile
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
                text = media.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (media.lastModified > 0) {
                Text(
                    text = DateUtils.getRelativeTimeSpanString(
                        media.lastModified,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS
                    ).toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    entry: RecentEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onDelete: () -> Unit,
) {
    val ms = entry.positionMs
    val menuState = rememberLongPressMenuState()
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .longPressMenu(menuState, onClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (entry.downloaded) Icons.Filled.PlayCircle
                else Icons.Filled.Download,
                contentDescription = if (entry.downloaded) null
                else "Not downloaded",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val when_ = if (entry.timestampMs > 0) DateUtils.getRelativeTimeSpanString(
                entry.timestampMs,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS
            ) else ""
            val subtitle = when {
                !entry.downloaded && ms > 1000 ->
                    "$when_  •  Resume at ${formatTime(ms)}  •  Not downloaded"
                !entry.downloaded -> "$when_  •  Not downloaded"
                ms > 1000 -> "$when_  •  Resume at ${formatTime(ms)}"
                else -> "$when_"
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        }

        MediaRowMenu(
            expanded = menuState.expanded,
            pressOffset = menuState.pressOffset,
            onDismiss = { menuState.dismiss() },
            onRemove = onRemove,
            onDelete = onDelete,
        )
    }
}

/**
 * Long-press context menu shared by the Recent + New rows and the
 * Folders-tab rows. Opens at the long-press point via [TouchDropdownMenu]
 * (top-left corner at the finger, clamped to stay on screen). [onRename]
 * is null where renaming does not apply.
 */
@Composable
internal fun MediaRowMenu(
    expanded: Boolean,
    pressOffset: androidx.compose.ui.geometry.Offset,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)?,
    onDelete: () -> Unit,
    onRename: (() -> Unit)? = null,
    deleteLabel: String = "Delete file",
    extraItems: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {},
) {
    TouchDropdownMenu(
        expanded = expanded,
        pressOffset = pressOffset,
        onDismiss = onDismiss,
        modifier = Modifier.width(220.dp),
    ) {
        if (onRename != null) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onRename()
                },
            )
        }
        if (onRemove != null) {
            DropdownMenuItem(
                text = { Text("Remove from Recents") },
                leadingIcon = { Icon(Icons.Filled.Close, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onRemove()
                },
            )
        }
        extraItems()
        DropdownMenuItem(
            text = { Text(deleteLabel, color = MaterialTheme.colorScheme.error) },
            leadingIcon = {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            onClick = {
                onDismiss()
                onDelete()
            },
        )
    }
}

@Composable
private fun FoldersPage(
    target: BrowseTarget?,
    childPath: List<String>,
    onChildPathChange: (List<String>) -> Unit,
    isActive: Boolean,
    onAddFolder: () -> Unit,
    onPlay: (uri: String, title: String) -> Unit,
) {
    if (target == null) {
        EmptyLibrary(
            modifier = Modifier.fillMaxSize(),
            onAdd = onAddFolder
        )
        return
    }

    val rootPath = target.childPath
    val canNavigateUp = childPath.size > rootPath.size
    BackHandler(enabled = isActive && canNavigateUp) {
        onChildPathChange(childPath.dropLast(1))
    }

    val browse = remember(target.rootUri, target.rootName, childPath) {
        BrowseTarget(target.rootUri, target.rootName, childPath)
    }

    FolderBrowser(
        screen = browse,
        isActive = isActive,
        canNavigateUp = canNavigateUp,
        onNavigateUp = {
            if (canNavigateUp) onChildPathChange(childPath.dropLast(1))
        },
        onOpenSubfolder = { onChildPathChange(childPath + it) },
        onPlayFile = onPlay,
    )
}

@Composable
private fun EmptyLibrary(modifier: Modifier = Modifier, onAdd: () -> Unit) {
    Column(
        modifier = modifier.clickable(onClick = onAdd),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Filled.Movie,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(72.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text("Videos folder needed", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Grant access to a folder with your videos on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Delete confirm for a SAF document uri — same DocumentsContract delete the
 * Files tab's folder.findFile(name).delete() ends up in. The actual delete
 * runs in the caller's onConfirm (page scope): this dialog's own scope is
 * cancelled the moment onDismiss unmounts it, which would abort the
 * delete/remove aftermath mid-flight.
 */
@Composable
private fun DeleteFileDialog(
    name: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete \"$name\"?") },
        text = { Text("This permanently deletes the file from storage.") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text("Delete") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
