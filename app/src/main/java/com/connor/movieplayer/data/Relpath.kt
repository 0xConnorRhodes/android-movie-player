package com.connor.movieplayer.data

import android.net.Uri
import android.provider.DocumentsContract

/**
 * Computes the path of a SAF document relative to a sync-root SAF tree, so the
 * same file is identified identically on every device and in the server's
 * video library (which lives under `/server/phone/sync/vids`).
 *
 * SAF document ids look like `primary:Movies/Sub/x.mkv`; the relative path is
 * simply the file's document id with the root's document id prefix removed.
 */
object Relpath {
    /**
     * Relative path of [fileUri] beneath the sync root [rootTreeUri], or null if
     * the file is not inside that tree. Returns "" for the root itself.
     */
    fun of(rootTreeUri: String, fileUri: String): String? {
        if (rootTreeUri.isEmpty()) return null
        val rootDoc = try {
            DocumentsContract.getTreeDocumentId(Uri.parse(rootTreeUri))
        } catch (_: Exception) {
            return null
        }
        val fileDoc = try {
            DocumentsContract.getDocumentId(Uri.parse(fileUri))
        } catch (_: Exception) {
            return null
        }
        if (fileDoc == rootDoc) return ""
        val prefix = if (rootDoc.endsWith("/")) rootDoc else "$rootDoc/"
        if (!fileDoc.startsWith(prefix)) return null
        return fileDoc.substring(prefix.length).trimStart('/')
    }

    /**
     * Inverse of [of]: build the SAF document uri for [relpath] beneath the sync
     * root [rootTreeUri], or null if it can't be constructed. Used to resolve a
     * server-side recent (keyed by relpath) back to a playable on-device uri.
     */
    fun uriFor(rootTreeUri: String, relpath: String): Uri? {
        if (rootTreeUri.isEmpty() || relpath.isEmpty()) return null
        return try {
            val tree = Uri.parse(rootTreeUri)
            val rootDoc = DocumentsContract.getTreeDocumentId(tree)
            val docId = if (rootDoc.endsWith("/")) "$rootDoc$relpath" else "$rootDoc/$relpath"
            DocumentsContract.buildDocumentUriUsingTree(tree, docId)
        } catch (_: Exception) {
            null
        }
    }
}
