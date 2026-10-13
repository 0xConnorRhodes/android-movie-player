package com.connor.movieplayer.ui

import android.net.Uri
import android.provider.DocumentsContract

/** Subfolder beneath the sync share the app browses by default. */
const val DEFAULT_SUBFOLDER = "vids"

/**
 * Best-effort SAF tree URI for the primary-storage sync/vids folder,
 * used as the initial location when launching the folder picker. On device
 * this is `/storage/emulated/0/sync/vids`; the user grants this folder
 * directly and the app browses it as-is.
 */
val DEFAULT_ROOT_URI: Uri =
    Uri.parse("content://com.android.externalstorage.documents/tree/primary:sync/vids")

/** Tree document id of the primary sync share root. */
private const val SYNC_TREE_ID = "primary:sync"

/** Tree document id of the primary sync/vids folder. */
private const val VIDS_TREE_ID = "primary:sync/vids"

/**
 * True iff [rootUri] is the primary-storage sync share root (`primary:sync`).
 * Used to pick a default playback-sync root. Matched by full tree id (not
 * display name) so a folder like `primary:sync/movies` isn't picked by its
 * last segment.
 */
fun isSyncShareRoot(rootUri: String): Boolean =
    treeIdOf(rootUri).equals(SYNC_TREE_ID, ignoreCase = true)

/** Tree document id of a SAF root uri (e.g. `primary:sync`), or "" if unparseable. */
fun treeIdOf(rootUri: String): String =
    runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(rootUri))
    }.getOrDefault("")

/**
 * The default browse target: `/storage/emulated/0/sync/vids`. The user
 * grants the `sync/vids` folder directly (tree id `primary:sync/vids`),
 * so browse it as-is; falls back to a `primary:sync` grant by descending
 * into [DEFAULT_SUBFOLDER]. Returns null until one of those is granted, so
 * a different granted folder (e.g. `primary:sync/movies` or the retired
 * `primary:Movies/vidsync`) is never browsed.
 */
fun defaultBrowseTarget(roots: List<String>): BrowseTarget? {
    val vids = roots.firstOrNull {
        treeIdOf(it).equals(VIDS_TREE_ID, ignoreCase = true)
    }
    if (vids != null) return BrowseTarget(vids, "vids", emptyList())
    val sync = roots.firstOrNull(::isSyncShareRoot)
    if (sync != null) return BrowseTarget(sync, "sync", listOf(DEFAULT_SUBFOLDER))
    return null
}
