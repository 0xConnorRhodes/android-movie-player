package com.connor.movieplayer.downloads

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.connor.movieplayer.data.FileRoots
import com.connor.movieplayer.data.Relpath
import java.io.File

/**
 * SAF tree helpers for downloads and the mirror rule. Everything is
 * keyed by relpath under the granted root, the same keying progress
 * sync uses, so a downloaded file lands exactly where a synced copy
 * would and resume positions keep working unchanged.
 */
object SafFiles {

    /** Partial-download suffix. A partial file is never playable and
     *  never listed (it is not a media name). */
    const val PART_SUFFIX = ".part"

    fun rootDoc(context: Context, rootUri: String): DocumentFile? {
        val path = FileRoots.pathOf(rootUri)
        if (path != null) {
            val f = File(path)
            return if (f.isDirectory) DocumentFile.fromFile(f) else null
        }
        return runCatching { DocumentFile.fromTreeUri(context, Uri.parse(rootUri)) }
            .getOrNull()
    }

    /** Resolve (optionally creating) the folder for [folderRelpath]
     *  ("" is the root itself). Null when it cannot be resolved or
     *  created, for example a read-only grant. */
    fun folderFor(
        context: Context,
        rootUri: String,
        folderRelpath: String,
        create: Boolean,
    ): DocumentFile? {
        var doc = rootDoc(context, rootUri) ?: return null
        if (folderRelpath.isEmpty()) return doc
        for (part in folderRelpath.split('/')) {
            if (part.isEmpty()) continue
            val next = doc.findFile(part)?.takeIf { it.isDirectory }
                ?: if (create) doc.createDirectory(part) else null
            doc = next ?: return null
        }
        return doc
    }

    fun fileFor(context: Context, rootUri: String, relpath: String): DocumentFile? {
        val folder = folderFor(
            context, rootUri, relpath.substringBeforeLast('/', ""), create = false
        ) ?: return null
        return folder.findFile(relpath.substringAfterLast('/'))
            ?.takeIf { it.isFile }
    }

    fun exists(context: Context, rootUri: String, relpath: String): Boolean =
        fileFor(context, rootUri, relpath) != null

    /** Delete one file by relpath. True when it is gone afterwards. */
    fun delete(context: Context, rootUri: String, relpath: String): Boolean {
        val file = fileFor(context, rootUri, relpath) ?: return true
        return runCatching { file.delete() }.getOrDefault(false)
    }

    /**
     * Every file under the root as relpath to document uri, walked
     * with one projected query per folder. Includes non-media files:
     * the mirror rule covers every file, however it got there.
     */
    fun walkFiles(context: Context, rootUri: String): Map<String, Uri> {
        val out = LinkedHashMap<String, Uri>()
        for ((relpath, file) in walkAll(context, rootUri)) out[relpath] = file.uri
        return out
    }

    /** Media files on device, keyed by relpath, with size and mtime
     *  (the New and Downloaded tabs' local half). */
    fun walkMedia(context: Context, rootUri: String): Map<String, LocalMediaFile> =
        walkAll(context, rootUri)
            .filterKeys { com.connor.movieplayer.data.MediaSupport.isMedia(it) }
            .mapValues { (_, f) ->
                LocalMediaFile(f.uri.toString(), f.size, f.lastModified)
            }

    /**
     * Media across every root a library may span (the library root
     * and the app's SD card dir). When one relpath exists in both
     * locations the first root wins, so the listing, playback, and
     * resume stay tied to the copy that was there first.
     */
    fun walkMediaAll(context: Context, roots: List<String>): Map<String, LocalMediaFile> {
        if (roots.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, LocalMediaFile>()
        for (root in roots.asReversed()) out.putAll(walkMedia(context, root))
        return out
    }

    /** Every file under the root (media or not), keyed by relpath.
     *  Used directly by the mirror rule; [walkFiles] and [walkMedia]
     *  project it. */
    private data class WalkedFile(val uri: Uri, val size: Long, val lastModified: Long)

    private fun walkAll(context: Context, rootUri: String): Map<String, WalkedFile> {
        val out = LinkedHashMap<String, WalkedFile>()
        val rootPath = FileRoots.pathOf(rootUri)
        if (rootPath != null) {
            val root = File(rootPath)
            val stack = ArrayDeque<Pair<File, String>>() // dir to relpath prefix
            stack.addLast(root to "")
            while (stack.isNotEmpty()) {
                val (dir, prefix) = stack.removeLast()
                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (f in children) {
                    val name = f.name
                    val relpath = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (f.isDirectory) stack.addLast(f to relpath)
                    else out[relpath] = WalkedFile(
                        uri = FileRoots.uriFor(f.absolutePath),
                        size = f.length(),
                        lastModified = f.lastModified(),
                    )
                }
            }
            return out
        }
        val tree = Uri.parse(rootUri)
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }
            .getOrNull() ?: return out
        val resolver = context.contentResolver
        val stack = ArrayDeque<Pair<String, String>>() // docId to relpath prefix
        stack.addLast(rootId to "")
        val seen = HashSet<String>()
        while (stack.isNotEmpty()) {
            val (parentId, prefix) = stack.removeLast()
            if (!seen.add(parentId)) continue
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            runCatching {
                resolver.query(childrenUri, PROJECTION, null, null, null)
            }.getOrNull()?.use { c ->
                val iId = c.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID
                )
                val iName = c.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                )
                val iMime = c.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )
                val iSize = c.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_SIZE
                )
                val iModified = c.getColumnIndexOrThrow(
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                )
                while (c.moveToNext()) {
                    val id = c.getString(iId) ?: continue
                    val name = c.getString(iName) ?: continue
                    val relpath = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (c.getString(iMime) ==
                        DocumentsContract.Document.MIME_TYPE_DIR
                    ) {
                        stack.addLast(id to relpath)
                    } else {
                        out[relpath] = WalkedFile(
                            uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                            size = if (c.isNull(iSize)) 0L else c.getLong(iSize),
                            lastModified = if (c.isNull(iModified)) 0L
                                else c.getLong(iModified),
                        )
                    }
                }
            }
        }
        return out
    }

    /** Media relpaths present on device, for downloaded counts. */
    fun localMediaRelpaths(context: Context, rootUri: String): Set<String> =
        walkFiles(context, rootUri).keys
            .filter { com.connor.movieplayer.data.MediaSupport.isMedia(it) }
            .toSet()

    /** [localMediaRelpaths] across every root a library may span. */
    fun localMediaRelpathsAll(context: Context, roots: List<String>): Set<String> {
        if (roots.isEmpty()) return emptySet()
        val out = HashSet<String>()
        for (root in roots) out += localMediaRelpaths(context, root)
        return out
    }

    /**
     * Free bytes on the volume holding the root. File-path roots
     * (the library folder, the app's SD card dir) stat their own
     * path, so a card root reports the card, never internal storage.
     * Tree uris use the storage volume for the uri where the platform
     * supports it, else the primary storage stat. -1 when unknown.
     */
    fun freeBytes(context: Context, rootUri: String): Long {
        val sm = context.getSystemService(StorageManager::class.java)
        val rootPath = FileRoots.pathOf(rootUri)
        if (rootPath != null) {
            if (sm != null) {
                val volume = runCatching { sm.getStorageVolume(File(rootPath)) }
                    .getOrNull()
                val uuid = volume?.uuid
                if (uuid != null && android.os.Build.VERSION.SDK_INT >= 29) {
                    val allocatable = runCatching {
                        sm.getAllocatableBytes(java.util.UUID.fromString(uuid))
                    }.getOrDefault(-1L)
                    if (allocatable >= 0) return allocatable
                }
            }
            return runCatching { StatFs(rootPath).availableBytes }
                .getOrDefault(-1L)
        }
        if (sm != null && android.os.Build.VERSION.SDK_INT >= 29) {
            val volume = runCatching { sm.getStorageVolume(Uri.parse(rootUri)) }
                .getOrNull()
            val uuid = volume?.uuid
            if (uuid != null) {
                val allocatable = runCatching {
                    sm.getAllocatableBytes(java.util.UUID.fromString(uuid))
                }.getOrDefault(-1L)
                if (allocatable >= 0) return allocatable
            }
        }
        return runCatching {
            StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        }.getOrDefault(-1L)
    }

    /** Relpath of a document uri under the root, or null. */
    fun relpathOf(rootUri: String, fileUri: String): String? =
        Relpath.of(rootUri, fileUri)

    private val PROJECTION = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )
}
