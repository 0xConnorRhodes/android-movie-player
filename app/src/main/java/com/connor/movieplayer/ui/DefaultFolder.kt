package com.connor.movieplayer.ui

import android.net.Uri
import android.provider.DocumentsContract

/** Subfolder beneath the Movies root the app browses by default. */
const val DEFAULT_SUBFOLDER = "vidsync"

/**
 * Canonical SAF tree URI for the primary-storage Movies folder, which on
 * device maps to `/storage/emulated/0/Movies`. The app browses
 * [DEFAULT_SUBFOLDER] inside it, i.e. `/storage/emulated/0/Movies/vidsync`.
 *
 * Passed as the initial location to the folder picker so the user grants
 * exactly this folder.
 */
val DEFAULT_ROOT_URI: Uri =
    Uri.parse("content://com.android.externalstorage.documents/tree/primary:Movies")

/** Tree document id of [DEFAULT_ROOT_URI]. */
private const val MOVIES_TREE_ID = "primary:Movies"

/**
 * True iff [rootUri] is the primary-storage Movies root (`primary:Movies`).
 *
 * Matched precisely (by full tree id, not by display name) so a differently
 * located granted folder — e.g. `primary:sync/movies` — is never mistaken
 * for the Movies root.
 */
fun isMoviesRoot(rootUri: String): Boolean =
    treeIdOf(rootUri).equals(MOVIES_TREE_ID, ignoreCase = true)

/** Tree document id of a SAF root uri (e.g. `primary:Movies`), or "" if unparseable. */
fun treeIdOf(rootUri: String): String =
    runCatching {
        DocumentsContract.getTreeDocumentId(Uri.parse(rootUri))
    }.getOrDefault("")

/**
 * The default browse target: `Movies/vidsync` on primary storage
 * (`/storage/emulated/0/Movies/vidsync`). Returns null until the user has
 * granted access to the Movies root, so callers can prompt for it instead of
 * browsing some other folder by mistake.
 */
fun defaultBrowseTarget(roots: List<String>): Screen.Browse? {
    val movies = roots.firstOrNull(::isMoviesRoot) ?: return null
    return Screen.Browse(movies, "Movies", listOf(DEFAULT_SUBFOLDER))
}
