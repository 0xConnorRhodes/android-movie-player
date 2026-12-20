package com.connor.movieplayer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.connor.movieplayer.App
import com.connor.movieplayer.data.FileRoots
import java.io.File

/**
 * In-app folder browser for picking the library root: shows the
 * subfolders of the current folder, ascending and descending, and hands
 * the chosen folder back as a file:// uri string.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderPickerScreen(
    onBack: () -> Unit,
    onPick: (String) -> Unit,
) {
    val storagePermissions = remember {
        arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        )
    }

    var grants by remember {
        mutableStateOf<Map<String, Boolean>>(emptyMap())
    }
    val requestPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result -> grants = result }
    LaunchedEffect(Unit) {
        val missing = storagePermissions.filter {
            ContextCompat.checkSelfPermission(
                App.get(), it
            ) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions.launch(storagePermissions)
    }

    var dir by remember {
        mutableStateOf(Environment.getExternalStorageDirectory())
    }
    var error by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Choose videos folder") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Text(
                text = dir.absolutePath,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val denied = storagePermissions.any { grants[it] == false }
            if (denied) {
                Text(
                    text = storagePermissions.joinToString(" ") { perm ->
                        "$perm=${if (grants[perm] == true) "granted" else "denied"}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Button(
                onClick = { onPick(FileRoots.uriFor(dir.absolutePath).toString()) },
                enabled = dir.canRead(),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(vertical = 8.dp),
            ) {
                Text("Use this folder")
            }
            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            val state = rememberLazyListState()
            val subdirs = remember(dir, grants) { listDirs(dir) }
            LaunchedEffect(subdirs) {
                if (subdirs == null) {
                    error = "${dir.absolutePath}: listFiles() returned null " +
                        "(unreadable or missing)"
                }
            }
            when (subdirs) {
                null -> {}
                else -> LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    if (dir.parentFile != null) {
                        item {
                            ListItem(
                                headlineContent = { Text("..") },
                                supportingContent = { Text("Parent folder") },
                                modifier = Modifier.clickable {
                                    error = null
                                    dir = dir.parentFile!!
                                },
                            )
                        }
                    }
                    items(subdirs, key = { it.absolutePath }) { f ->
                        ListItem(
                            headlineContent = { Text(f.name) },
                            leadingContent = {
                                Icon(Icons.Filled.Folder, contentDescription = null)
                            },
                            modifier = Modifier.clickable {
                                error = null
                                dir = f
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Readable subfolders of [dir], or null when the folder cannot be listed. */
private fun listDirs(dir: File): List<File>? {
    val children = try {
        dir.listFiles()
    } catch (e: SecurityException) {
        null
    } ?: return null
    return children.filter { it.isDirectory }.sortedBy { it.name.lowercase() }
}
