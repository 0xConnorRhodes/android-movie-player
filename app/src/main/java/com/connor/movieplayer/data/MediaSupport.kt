package com.connor.movieplayer.data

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
     */
    fun listMediaRecursive(root: DocumentFile): List<BrowseItem.Media> {
        val out = ArrayList<BrowseItem.Media>()
        val stack = ArrayDeque<DocumentFile>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            dir.listFiles().forEach { child ->
                if (!child.exists() || !child.canRead() || child.name == null) return@forEach
                if (child.isDirectory) {
                    stack.addLast(child)
                } else if (child.isFile && MediaSupport.isMedia(child.name!!)) {
                    out += BrowseItem.Media(
                        name = child.name!!,
                        uri = child.uri.toString(),
                        isVideo = MediaSupport.isVideo(child.name!!),
                        size = child.length(),
                        lastModified = child.lastModified()
                    )
                }
            }
        }
        return out
    }
}
