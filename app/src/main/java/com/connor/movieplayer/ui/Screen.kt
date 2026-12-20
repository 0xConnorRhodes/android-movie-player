package com.connor.movieplayer.ui

import android.net.Uri
import android.provider.DocumentsContract
import com.connor.movieplayer.data.FileRoots

/** Manual navigation back-stack entry. */
sealed class Screen {
    /** Home pager: Recents (page 0) + Folders (page 1). */
    data object Home : Screen()

    data class Player(val uri: String, val title: String) : Screen()

    data object Settings : Screen()

    /** Download queue (selective downloads). */
    data object Downloads : Screen()

    /** Search across the unified library. */
    data object Search : Screen()

    /** Gesture assignments, pushed from Settings. */
    data object Gestures : Screen()

    /** In-app folder browser for picking the library root. */
    data object PickFolder : Screen()
}

/**
 * Folder location for the Home Folders tab (not a nav destination — browsing
 * stays inside the pager so Recents ↔ Folders swipe still works). The root is
 * a folder the user granted through the system picker; there is no default.
 */
data class BrowseTarget(
    val rootUri: String,
    val rootName: String,
    val childPath: List<String> = emptyList()
) {
    val displayName: String
        get() = if (childPath.isEmpty()) rootName else childPath.last()
    val breadcrumb: List<String>
        get() = listOf(rootName) + childPath
}

/** Tree document id of a SAF root uri (e.g. `primary:Movies`), or the path
 *  for a file-path root (`file:///storage/emulated/0/Movies` → that path),
 *  or "" if unparseable. */
fun treeIdOf(rootUri: String): String {
    FileRoots.pathOf(rootUri)?.let { return it }
    return runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(rootUri))
    }.getOrDefault("")
}

/**
 * Display name for a granted root: the last segment of its tree document id
 * (`primary:home/Videos` → `Videos`), or the last path segment for a
 * file-path root. Pure string derivation — no provider query — so it is
 * safe to call during composition.
 */
fun rootDisplayName(rootUri: String): String {
    val path = FileRoots.pathOf(rootUri)
    if (path != null) return path.trimEnd('/').substringAfterLast('/').ifEmpty { "folder" }
    return treeIdOf(rootUri).substringAfter(':').substringAfterLast('/')
        .ifEmpty { "folder" }
}
