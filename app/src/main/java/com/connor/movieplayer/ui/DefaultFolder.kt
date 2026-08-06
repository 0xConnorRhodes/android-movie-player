package com.connor.movieplayer.ui

import android.net.Uri
import android.provider.DocumentsContract

/** Subfolder beneath the Movies root the app browses by default. */
const val DEFAULT_SUBFOLDER = "vidsync"

/**
 * Best-effort SAF tree URI for the primary-storage Movies/vidsync folder,
 * used as the initial location when launching the folder picker. On device
 * this is `/storage/emulated/0/Movies/vidsync`; the user grants this folder
 * directly and the app browses it as-is.
 */
val DEFAULT_ROOT_URI: Uri =
    Uri.parse("content://com.android.externalstorage.documents/tree/primary:Movies/vidsync")

/** Tree document id of the primary Movies root. */
private const val MOVIES_TREE_ID = "primary:Movies"

/** Tree document id of the primary Movies/vidsync folder. */
private const val VIDSINC_TREE_ID = "primary:Movies/vidsync"

/**
 * True iff [rootUri] is the primary-storage Movies root (`primary:Movies`).
 * Used to pick a default playback-sync root. Matched by full tree id (not
 * display name) so a folder like `primary:sync/movies` isn't picked by its
 * last segment.
 */
fun isMoviesRoot(rootUri: String): Boolean =
    treeIdOf(rootUri).equals(MOVIES_TREE_ID, ignoreCase = true)

/** Tree document id of a SAF root uri (e.g. `primary:Movies`), or "" if unparseable. */
fun treeIdOf(rootUri: String): String =
    runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(rootUri))
    }.getOrDefault("")

/**
 * The default browse target: `/storage/emulated/0/Movies/vidsync`. The user
 * grants the `Movies/vidsync` folder directly (tree id `primary:Movies/vidsync`),
 * so browse it as-is; falls back to a `primary:Movies` grant by descending
 * into [DEFAULT_SUBFOLDER]. Returns null until one of those is granted, so a
 * different granted folder (e.g. `primary:sync/movies`) is never browsed.
 */
fun defaultBrowseTarget(roots: List<String>): Screen.Browse? {
    val vidsync = roots.firstOrNull {
        treeIdOf(it).equals(VIDSINC_TREE_ID, ignoreCase = true)
    }
    if (vidsync != null) return Screen.Browse(vidsync, "vidsync", emptyList())
    val movies = roots.firstOrNull(::isMoviesRoot)
    if (movies != null) return Screen.Browse(movies, "Movies", listOf(DEFAULT_SUBFOLDER))
    return null
}
