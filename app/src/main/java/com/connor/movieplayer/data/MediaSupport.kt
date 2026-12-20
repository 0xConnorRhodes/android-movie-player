package com.connor.movieplayer.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.data.FileRoots
import java.io.File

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

    /** [isEmpty] = no visible children (subfolders or media) — grays the row. */
    data class Dir(override val name: String, val isEmpty: Boolean) : BrowseItem()
    data class Media(
        override val name: String,
        val uri: String,
        val isVideo: Boolean,
        val size: Long,
        val lastModified: Long
    ) : BrowseItem()
}

/**
 * One visible child's change-detection stamp: identity plus the fields
 * whose change can alter how the child renders in a folder listing.
 * See [FolderListing.childStamps].
 */
data class ChildStamp(
    val name: String,
    val isDir: Boolean,
    val lastModified: Long,
    val size: Long,
)

/**
 * Lists a SAF folder in a single [ContentResolver.query].
 *
 * [DocumentFile.listFiles] returns only document ids — every later attribute
 * access (`exists`, `canRead`, `name`, `isDirectory`, `isFile`, `length`,
 * `lastModified`) is its own content-provider IPC. A show folder with dozens
 * of videos (lil_bill has ~50, many of them in-progress `.part` downloads)
 * therefore costs hundreds of round-trips and the Folders tab sits on its
 * spinner until the walk finishes — or forever, if a probe stalls. Projecting
 * all columns we need collapses that to one query per folder. Same discipline
 * as [listMediaRecursive].
 */
object FolderListing {
    /**
     * Immediate children of [folder] (dirs + media files). [treeUri] is the
     * SAF grant; [folder] may be that tree or a descendant. File-path roots
     * (file:// tree uri, RawDocumentFile folder) list through java.io.File.
     */
    fun list(context: Context, treeUri: Uri, folder: DocumentFile): List<BrowseItem> {
        val path = FileRoots.pathOf(folder.uri)
        if (path != null) return listFile(File(path)).items
        val resolver = context.contentResolver
        val parent = folderDocumentId(folder.uri) ?: return emptyList()
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent)
        val pendingDirs = ArrayList<Pair<String, String>>() // name to document id
        val files = ArrayList<BrowseItem.Media>()
        runCatching {
            resolver.query(childrenUri, PROJECTION, null, null, null)
        }.getOrNull()?.use { c ->
            val iId = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val iName = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val iMod = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val iSize = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            while (c.moveToNext()) {
                val id = c.getString(iId) ?: continue
                val name = c.getString(iName) ?: continue
                if (name.startsWith(".")) continue
                val mime = c.getString(iMime)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    pendingDirs += name to id
                } else if (MediaSupport.isMedia(name)) {
                    files += BrowseItem.Media(
                        name = name,
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
                        isVideo = MediaSupport.isVideo(name),
                        size = if (c.isNull(iSize)) 0L else c.getLong(iSize),
                        lastModified = if (c.isNull(iMod)) 0L else c.getLong(iMod),
                    )
                }
            }
        }
        // One extra projected query per subfolder (early-exit at the first
        // visible child) so the list can gray out empty folders. Same single
        // query discipline as the parent listing — never DocumentFile probes.
        val dirs = pendingDirs.map { (name, id) ->
            BrowseItem.Dir(name, isEmpty = !hasVisibleChildren(resolver, treeUri, id))
        }
        return dirs.sortedBy { it.name.lowercase() } +
            files.sortedBy { it.name.lowercase() }
    }

    /**
     * True if [parentDocId] has at least one visible child (a subfolder or a
     * supported media file). Stops at the first hit, so a non-empty folder
     * usually costs one round-trip.
     */
    private fun hasVisibleChildren(
        resolver: ContentResolver,
        treeUri: Uri,
        parentDocId: String,
    ): Boolean {
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        runCatching {
            resolver.query(childrenUri, CHILD_PROJECTION, null, null, null)
        }.getOrNull()?.use { c ->
            val iName = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                if (name.startsWith(".")) continue
                if (c.getString(iMime) == DocumentsContract.Document.MIME_TYPE_DIR) return true
                if (MediaSupport.isMedia(name)) return true
            }
        }
        return false
    }

    /**
     * Children of a file-path folder: one java.io listing (no per-child
     * probes, the local filesystem is not IPC), same output shape, ordering,
     * and dot-skip as the SAF listing. The raw read failure (listFiles()
     * returning null, or the SecurityException some mounts throw) comes
     * back verbatim in [FileListResult.error] for the UI to show.
     */
    fun listFile(dir: File): FileListResult {
        val children = try {
            dir.listFiles()
        } catch (e: SecurityException) {
            return FileListResult(emptyList(), e.toString())
        } ?: return FileListResult(
            emptyList(), "$dir: listFiles() returned null (unreadable or missing)"
        )
        val dirs = ArrayList<BrowseItem.Dir>()
        val files = ArrayList<BrowseItem.Media>()
        for (f in children) {
            val name = f.name
            if (name.startsWith(".")) continue
            if (f.isDirectory) {
                dirs += BrowseItem.Dir(name, isEmpty = !hasVisibleFileChild(f))
            } else if (MediaSupport.isMedia(name)) {
                files += BrowseItem.Media(
                    name = name,
                    uri = FileRoots.uriFor(f.absolutePath).toString(),
                    isVideo = MediaSupport.isVideo(name),
                    size = f.length(),
                    lastModified = f.lastModified(),
                )
            }
        }
        return FileListResult(
            dirs.sortedBy { it.name.lowercase() } + files.sortedBy { it.name.lowercase() },
            null,
        )
    }

    /** True if [dir] has at least one visible child (subfolder or media). */
    private fun hasVisibleFileChild(dir: File): Boolean {
        val children = dir.listFiles() ?: return false
        for (f in children) {
            val name = f.name
            if (name.startsWith(".")) continue
            if (f.isDirectory || MediaSupport.isMedia(name)) return true
        }
        return false
    }

    /**
     * Change-detection stamps for [folder]'s visible children — the same
     * single projected query [list] opens with, reduced to one
     * [ChildStamp] per child (subfolders and media files; dotfiles and
     * non-media files never render, so they are excluded) and sorted by
     * name. Comparing a fresh stamp list against the one stored with a
     * cached listing tells whether the full listing (with its
     * per-subfolder emptiness probes) could have changed: a file added
     * inside a subfolder moves that subfolder's own lastModified on the
     * local storage provider, so the parent's stamps see it. Null when
     * the folder's children cannot be queried at all — callers treat
     * that as "changed" and rescan.
     */
    fun childStamps(context: Context, treeUri: Uri, folder: DocumentFile): List<ChildStamp>? {
        val path = FileRoots.pathOf(folder.uri)
        if (path != null) {
            val children = try {
                File(path).listFiles()
            } catch (_: SecurityException) {
                return null
            } ?: return null
            val stamps = ArrayList<ChildStamp>()
            for (f in children) {
                val name = f.name
                if (name.startsWith(".")) continue
                val isDir = f.isDirectory
                if (!isDir && !MediaSupport.isMedia(name)) continue
                stamps += ChildStamp(
                    name = name,
                    isDir = isDir,
                    lastModified = f.lastModified(),
                    size = f.length(),
                )
            }
            return stamps.sortedBy { it.name.lowercase() }
        }
        val resolver = context.contentResolver
        val parent = folderDocumentId(folder.uri) ?: return null
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parent)
        val cursor = runCatching {
            resolver.query(childrenUri, PROJECTION, null, null, null)
        }.getOrNull() ?: return null
        val stamps = ArrayList<ChildStamp>()
        cursor.use { c ->
            val iName = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val iMime = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val iMod = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val iSize = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                if (name.startsWith(".")) continue
                val isDir = c.getString(iMime) == DocumentsContract.Document.MIME_TYPE_DIR
                if (!isDir && !MediaSupport.isMedia(name)) continue
                stamps += ChildStamp(
                    name = name,
                    isDir = isDir,
                    lastModified = if (c.isNull(iMod)) 0L else c.getLong(iMod),
                    size = if (c.isNull(iSize)) 0L else c.getLong(iSize),
                )
            }
        }
        return stamps.sortedBy { it.name.lowercase() }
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
        val startPath = FileRoots.pathOf(root.uri)
        if (startPath != null) {
            val out = ArrayList<BrowseItem.Media>()
            val stack = ArrayDeque<File>()
            stack.addLast(File(startPath))
            while (stack.isNotEmpty()) {
                val dir = stack.removeLast()
                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (f in children) {
                    val name = f.name
                    if (name.startsWith(".")) continue
                    if (f.isDirectory) {
                        stack.addLast(f)
                    } else if (MediaSupport.isMedia(name)) {
                        out += BrowseItem.Media(
                            name = name,
                            uri = FileRoots.uriFor(f.absolutePath).toString(),
                            isVideo = MediaSupport.isVideo(name),
                            size = f.length(),
                            lastModified = f.lastModified(),
                        )
                    }
                }
            }
            return out
        }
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
                    if (name.startsWith(".")) continue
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

    private val CHILD_PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
    )
}

/** A file-path folder's listing plus the raw read failure, if any. */
class FileListResult(val items: List<BrowseItem>, val error: String?)
