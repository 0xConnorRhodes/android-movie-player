package com.connor.movieplayer.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.connor.movieplayer.App
import com.connor.movieplayer.data.RecentEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onOpenFolder: (rootUri: String, rootName: String) -> Unit,
    onPlayRecent: (uri: String, title: String) -> Unit,
    onShowPlayer: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val library = App.get().library

    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) library.add(uri)
    }

    // Whenever Home becomes visible again (e.g. backing out of the player),
    // land on the Recents page so it's the default view.
    LifecycleResumeEffect(Unit) {
        scope.launch { pagerState.scrollToPage(0) }
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Movie Player") },
                    actions = {
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Filled.Settings, contentDescription = "Settings")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
                TabRow(selectedTabIndex = pagerState.currentPage) {
                    Tab(
                        selected = pagerState.currentPage == 0,
                        onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                        text = { Text("Recent") }
                    )
                    Tab(
                        selected = pagerState.currentPage == 1,
                        onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                        text = { Text("Folders") }
                    )
                }
            }
        },
        floatingActionButton = {
            // Only show "add folder" while on the Folders page.
            if (pagerState.currentPage == 1) {
                FloatingActionButton(onClick = { pickFolder.launch(null) }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add folder")
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f)
            ) { page ->
                when (page) {
                    0 -> RecentsPage(
                        onPlay = onPlayRecent,
                        onOpenFolders = {
                            scope.launch { pagerState.animateScrollToPage(1) }
                        }
                    )
                    1 -> FoldersPage(
                        onOpenFolder = onOpenFolder,
                        onAddFolder = { pickFolder.launch(null) }
                    )
                }
            }

            NowPlayingBar(
                onClick = onShowPlayer,
                onTogglePlay = { App.get().player.controller.value?.togglePlayPause() }
            )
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

    var pendingRemove by remember { mutableStateOf<String?>(null) }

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
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)
        ) {
            items(list, key = { it.uri }) { entry ->
                RecentRow(
                    entry = entry,
                    onClick = { onPlay(entry.uri, entry.title) },
                    onRemove = { pendingRemove = entry.uri }
                )
            }
        }
    }

    pendingRemove?.let { uri ->
        val title = list.firstOrNull { it.uri == uri }?.title ?: "this entry"
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove from recent?") },
            text = { Text("Removes \"$title\" from the recent list. The file is not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    recents.remove(uri)
                    pendingRemove = null
                    refreshKey++
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(
    entry: RecentEntry,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val ms = entry.positionMs
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onRemove)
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
                Icons.Filled.PlayCircle,
                contentDescription = null,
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
            val subtitle = if (ms > 1000) "$when_  •  Resume at ${formatTime(ms)}" else "$when_"
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FoldersPage(
    onOpenFolder: (rootUri: String, rootName: String) -> Unit,
    onAddFolder: () -> Unit
) {
    val library = App.get().library
    var refreshKey by remember { mutableIntStateOf(0) }
    val roots = remember(refreshKey) { library.roots() }
    var pendingRemove by remember { mutableStateOf<String?>(null) }

    if (roots.isEmpty()) {
        EmptyLibrary(
            modifier = Modifier.fillMaxSize(),
            onAdd = onAddFolder
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)
        ) {
            items(roots, key = { it }) { root ->
                FolderRow(
                    rootUri = root,
                    onOpen = { onOpenFolder(root, displayNameOf(root)) },
                    onRemove = { pendingRemove = root }
                )
            }
        }
    }

    pendingRemove?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("Remove folder?") },
            text = { Text("This removes the folder from your library. The files are not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    library.remove(uri)
                    pendingRemove = null
                    refreshKey++
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun FolderRow(rootUri: String, onOpen: () -> Unit, onRemove: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val info by produceState<Pair<String, String>?>(
        initialValue = null,
        rootUri
    ) {
        value = withContext(Dispatchers.IO) {
            val doc = DocumentFile.fromTreeUri(context, Uri.parse(rootUri))
            val name = doc?.name ?: "Folder"
            val sub = decodeTreePath(rootUri)
            name to sub
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Folder, contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(modifier = Modifier
            .weight(1f)
            .padding(horizontal = 12.dp)) {
            Text(
                text = info?.first ?: "Loading…",
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val sub = info?.second
            if (!sub.isNullOrBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = Icons.Filled.Delete,
            contentDescription = "Remove",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clickable(onClick = onRemove)
                .padding(8.dp)
        )
    }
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
        Text("No folders yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap to add a folder containing your movies.\nYou'll browse it like a file manager.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

private fun displayNameOf(rootUri: String): String {
    val decoded = decodeTreePath(rootUri)
    return decoded.substringAfterLast('/').ifBlank { "Folder" }
}

/** Best-effort human path from a SAF tree uri (e.g. primary:Movies/Foo -> Movies/Foo). */
fun decodeTreePath(uri: String): String {
    return try {
        val tree = Uri.parse(uri)
        val seg = tree.lastPathSegment ?: return ""
        // seg looks like "primary:Movies/Sub" or "1234-5678:Movies"
        seg.substringAfter(':').replace("/", " / ")
    } catch (_: Exception) {
        ""
    }
}
