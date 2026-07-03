package com.connor.movieplayer.data

import android.net.Uri
import android.provider.DocumentsContract

/**
 * Computes the path of a SAF document relative to a sync-root SAF tree, so the
 * same file is identified identically on every device and on the Jellyfin side
 * (where it lives under `/server/jf_videos`).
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
}
