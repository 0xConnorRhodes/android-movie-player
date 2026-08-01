package com.connor.movieplayer.ui

import android.net.Uri

/**
 * The default place the app looks for files: the "vidsync" subfolder inside
 * the Movies root (i.e. Movies/vidsync).
 */
const val DEFAULT_SUBFOLDER = "vidsync"

/**
 * The default browse target for the given library roots.
 *
 * Prefers a root whose display name is "Movies", descended into
 * [DEFAULT_SUBFOLDER] (Movies/vidsync); otherwise falls back to the first
 * root at its top level. Returns null when no roots are configured.
 */
fun defaultBrowseTarget(roots: List<String>): Screen.Browse? {
    if (roots.isEmpty()) return null
    val rootUri = roots.firstOrNull { displayNameOf(it).equals("Movies", ignoreCase = true) }
        ?: roots.first()
    val rootName = displayNameOf(rootUri)
    val childPath =
        if (rootName.equals("Movies", ignoreCase = true)) listOf(DEFAULT_SUBFOLDER) else emptyList()
    return Screen.Browse(rootUri, rootName, childPath)
}

internal fun displayNameOf(rootUri: String): String {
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
