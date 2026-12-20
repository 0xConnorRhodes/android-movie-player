package com.connor.movieplayer.data

import android.net.Uri
import java.io.File

/**
 * File-path library roots (`file:///storage/emulated/0/Movies`), the
 * representation used where a tree grant is not available. Everything the
 * SAF tree uri form carries (root identity, child identity, relpath keying)
 * has a path counterpart here, so both root kinds flow through the same
 * stores and sync documents.
 */
object FileRoots {
    /** Absolute path of a file-scheme uri, or null for any other scheme. */
    fun pathOf(uri: Uri): String? =
        if (uri.scheme == "file") uri.path?.takeIf { it.isNotEmpty() } else null

    /** Absolute path of a file-scheme uri string, or null otherwise. */
    fun pathOf(uri: String): String? = pathOf(Uri.parse(uri))

    /** The file-scheme uri for [path]. */
    fun uriFor(path: String): Uri = Uri.fromFile(File(path))
}
