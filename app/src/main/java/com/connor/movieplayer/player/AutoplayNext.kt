package com.connor.movieplayer.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.data.BrowseItem
import com.connor.movieplayer.data.FolderListing

/**
 * Autoplay-next selection: the video after the current one in the same
 * folder, in the folder listing's displayed order (FolderListing sorts
 * file names alphanumeric, case-insensitive; folders sort before files
 * but are not playable, so the playable order is the media order).
 * Playback never spans folders and never wraps: the last video in a
 * folder has no next.
 */
object AutoplayNext {

    /**
     * Whether toggling autoplay should immediately advance: only the
     * off-to-on transition while the player sits in the ended state
     * (current video reached its natural end and stopped). Toggling on
     * in any other state only arms autoplay; toggling off never advances.
     */
    fun shouldAdvanceOnToggle(wasOn: Boolean, isOn: Boolean, isEnded: Boolean): Boolean =
        !wasOn && isOn && isEnded

    /** Next item after [currentUri] in [ordered], or null at the end / unknown. */
    fun nextMedia(ordered: List<BrowseItem.Media>, currentUri: String): BrowseItem.Media? {
        val i = ordered.indexOfFirst { it.uri == currentUri }
        if (i < 0) return null
        return ordered.getOrNull(i + 1)
    }

    /** Parent folder's document id for a SAF document id, or null at the tree root. */
    fun parentDocumentId(documentId: String): String? =
        documentId.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }

    /**
     * Resolve the next video for [currentUri] (a SAF tree document uri)
     * by listing its parent folder the same way the Folders tab does.
     * When the current item is a video, only videos are candidates (an
     * audio file sitting between two videos is not "the next video").
     * Null when the uri is not a SAF document, the folder cannot be
     * listed, or the current video is the folder's last.
     */
    fun resolveNext(context: Context, currentUri: String): BrowseItem.Media? {
        val uri = Uri.parse(currentUri)
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return null
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: return null
        val parentId = parentDocumentId(docId) ?: return null
        val authority = uri.authority ?: return null
        val treeUri = DocumentsContract.buildTreeDocumentUri(authority, treeId)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val folder = DocumentFile.fromSingleUri(context, parentUri) ?: return null
        val media = FolderListing.list(context, treeUri, folder)
            .filterIsInstance<BrowseItem.Media>()
        val current = media.firstOrNull { it.uri == currentUri } ?: return null
        val candidates = if (current.isVideo) media.filter { it.isVideo } else media
        return nextMedia(candidates, currentUri)
    }
}
