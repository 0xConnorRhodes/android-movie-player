package com.connor.movieplayer.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

object MediaSupport {
    private val VIDEO =
        setOf("mp4", "mkv", "webm", "avi", "mov", "flv", "ts", "m4v", "3gp", "mpeg", "mpg", "ogv")
    private val AUDIO = setOf("mp3", "aac", "flac", "wav", "m4a", "ogg", "opus", "amr", "wma")
    private val ALL = VIDEO + AUDIO

    fun isMedia(name: String): Boolean {
        val i = name.lastIndexOf('.')
        if (i < 0 || i == name.length - 1) return false
        return ALL.contains(name.substring(i + 1).lowercase())
    }

    fun isVideo(name: String): Boolean {
        val i = name.lastIndexOf('.')
        if (i < 0 || i == name.length - 1) return false
        return VIDEO.contains(name.substring(i + 1).lowercase())
    }

    fun speedLabel(speed: Float): String {
        val s = "%.2f".format(speed)
        return s.trimEnd('0').trimEnd('.') + "x"
    }
}

sealed class BrowseItem {
    abstract val name: String
    data class Dir(override val name: String) : BrowseItem()
    data class Media(
        override val name: String,
        val uri: String,
        val isVideo: Boolean,
        val size: Long,
        val lastModified: Long
    ) : BrowseItem()
}

object FolderListing {
    fun list(folder: DocumentFile): List<BrowseItem> {
        val children = folder.listFiles().filter { it.exists() && it.canRead() && it.name != null }
        val dirs = children.filter { it.isDirectory }
            .map { BrowseItem.Dir(it.name!!) }
            .sortedBy { it.name.lowercase() }
        val files = children.filter { it.isFile && MediaSupport.isMedia(it.name!!) }
            .map {
                BrowseItem.Media(
                    name = it.name!!,
                    uri = it.uri.toString(),
                    isVideo = MediaSupport.isVideo(it.name!!),
                    size = it.length(),
                    lastModified = it.lastModified()
                )
            }
            .sortedBy { it.name.lowercase() }
        return dirs + files
    }

    /**
     * Recursively walk [root] and return every supported media file (no
     * directories), so the "New" tab can surface the files most recently
     * synced to the device ordered by filesystem mtime.
     *
     * Uses a single [ContentResolver.query] per folder with a full column
     * projection, rather than [DocumentFile] per-attribute calls (each of
     * which is its own SAF query). A naive recursive listFiles() walk costs
     * ~5 queries per child and never finishes on a real library; this is one
     * query per folder.
     *
     * [treeUri] is the granted tree URI (the SAF grant); child queries are
     * built against it. [root] is the folder to start from (may be the tree
     * root or a descendant reached via childPath navigation) — its document id
     * is resolved in a way that works for both forms.
     */
    fun listMediaRecursive(
        context: Context,
        treeUri: Uri,
        root: DocumentFile,
    ): List<BrowseItem.Media> {
        val resolver = context.contentResolver
        val out = ArrayList<BrowseItem.Media>()
        val startParent = folderDocumentId(root.uri) ?: return out
        // document ids still to visit; guard against alias cycles.
        val stack = ArrayDeque<String>()
        val seen = HashSet<String>()
        stack.addLast(startParent)
        seen.add(startParent)
        while (stack.isNotEmpty()) {
            val parent = stack.removeLast()
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent)
            val cursor = runCatching { resolver.query(childrenUri, PROJECTION, null, null, null) }
                .getOrNull() ?: continue
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    val lm = if (c.isNull(3)) 0L else c.getLong(3)
                    val size = if (c.isNull(4)) 0L else c.getLong(4)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (seen.add(id)) stack.addLast(id)
                    } else if (MediaSupport.isMedia(name)) {
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        out += BrowseItem.Media(
                            name = name,
                            uri = childUri.toString(),
                            isVideo = MediaSupport.isVideo(name),
                            size = size,
                            lastModified = lm,
                        )
                    }
                }
            }
        }
        return out
    }

    /**
     * Document id of a tree folder [DocumentFile], whether it is the tree root
     * (`/tree/<id>`) or a descendant reached by navigation
     * (`/tree/<treeId>/document/<docId>`). Try the document form first: for a
     * descendant, [DocumentsContract.getTreeDocumentId] would wrongly return
     * the grant's tree id rather than the folder's own id.
     */
    private fun folderDocumentId(uri: Uri): String? =
        runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()

    private val PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        DocumentsContract.Document.COLUMN_SIZE,
    )
}
