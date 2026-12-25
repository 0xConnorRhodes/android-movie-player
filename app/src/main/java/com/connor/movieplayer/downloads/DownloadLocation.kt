package com.connor.movieplayer.downloads

import android.content.Context
import android.os.storage.StorageManager
import com.connor.movieplayer.data.FileRoots
import java.io.File

/**
 * Where new downloads are written.
 *
 * Internal storage means the library root the app browses and syncs
 * through: the same place downloads have always landed. When the SD
 * card toggle is on and the device has a removable volume, new
 * downloads land in the app's own directory on that volume
 * (Android/data/<pkg>/files on the card), which needs no storage
 * permission. Files already downloaded stay where they are; a
 * library can hold videos in both locations.
 */
object DownloadLocation {

    /**
     * The storage-location decision, shared by the download queue and
     * the Settings summary: toggle state and card presence in,
     * chosen root out. The card wins only when the toggle is on and
     * a card root exists; otherwise downloads fall back to the
     * library root. Null only when there is nowhere to download at
     * all (no library root granted and no card).
     */
    fun choose(
        sdCardDownloads: Boolean,
        cardRoot: String?,
        libraryRoot: String?,
    ): String? = if (sdCardDownloads && cardRoot != null) cardRoot else libraryRoot

    /**
     * The app's files directory on a removable volume as a file-scheme
     * root uri ("file:///storage/XXXX-XXXX/Android/data/<pkg>/files"),
     * or null when no removable volume is mounted. The removable
     * check goes through StorageManager so an emulated or USB volume
     * counts and the primary external storage never does.
     */
    fun cardRoot(context: Context): String? {
        val dirs = runCatching { context.getExternalFilesDirs(null) }.getOrNull()
            ?: return null
        val sm = context.getSystemService(StorageManager::class.java)
        for (dir in dirs) {
            if (dir == null) continue
            val removable = runCatching { sm?.getStorageVolume(dir)?.isRemovable }
                .getOrNull()
            if (removable != true) continue
            // getExternalFilesDirs usually creates the directory; a
            // card inserted since the last call may not have it yet.
            val ready = runCatching { dir.isDirectory || dir.mkdirs() }
                .getOrDefault(false) && dir.isDirectory
            if (ready) return FileRoots.uriFor(dir.absolutePath).toString()
        }
        return null
    }
}
