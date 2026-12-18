package com.connor.movieplayer.downloads

import com.connor.movieplayer.data.BrowseItem
import org.json.JSONArray
import org.json.JSONObject

/** Catalog server setup: the server URL from Settings plus the
 *  sync username and password the app already stores, sent as HTTP
 *  Basic auth (the server validates them against its sync store). */
data class CatalogConfig(
    val baseUrl: String,
    val username: String,
    val password: String,
)

/** One video in the server catalog. [relpath] is relative to the
 *  library root, the same keying progress sync uses. */
data class CatalogItem(
    val relpath: String,
    val size: Long,
    val durationMs: Long,
    val hasThumbnail: Boolean,
) {
    val name: String get() = relpath.substringAfterLast('/')
    val folder: String get() = relpath.substringBeforeLast('/', "")
}

/** Parse a catalog response body: {"movies": [...]} from the server
 *  (a bare array or {"items": [...]} is also accepted). Each item
 *  needs relpath and size; durationMs may be null until the server
 *  probe fills it, and thumb says whether a thumbnail is cached.
 *  Items without a usable relpath are dropped. Throws on a body
 *  that is not JSON. */
fun parseCatalog(body: String): List<CatalogItem> {
    val trimmed = body.trim()
    val arr: JSONArray = if (trimmed.startsWith("[")) {
        JSONArray(trimmed)
    } else {
        JSONObject(trimmed).let {
            it.optJSONArray("movies") ?: it.optJSONArray("items")
        } ?: JSONArray()
    }
    val out = ArrayList<CatalogItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val relpath = o.optString("relpath").ifEmpty { o.optString("path") }
            .trim().trimStart('/')
        if (relpath.isEmpty() || relpath.contains("..")) continue
        val durationMs = when {
            o.has("durationMs") -> o.optLong("durationMs")
            o.has("duration_ms") -> o.optLong("duration_ms")
            o.has("duration") -> (o.optDouble("duration", 0.0) * 1000).toLong()
            else -> 0L
        }
        out += CatalogItem(
            relpath = relpath,
            size = o.optLong("size"),
            durationMs = durationMs.coerceAtLeast(0L),
            hasThumbnail = o.optBoolean("thumb", o.optBoolean("thumbnail", false)),
        )
    }
    return out.sortedBy { it.relpath.lowercase() }
}

fun encodeCatalog(items: List<CatalogItem>): String {
    val arr = JSONArray()
    for (item in items) {
        arr.put(
            JSONObject()
                .put("relpath", item.relpath)
                .put("size", item.size)
                .put("durationMs", item.durationMs)
                .put("thumbnail", item.hasThumbnail)
        )
    }
    return JSONObject().put("items", arr).toString()
}

/** Download state of one catalog video on this device. */
enum class DownloadState {
    DOWNLOADED, UNDOWNLOADED, QUEUED, DOWNLOADING, WAITING_WIFI, PAUSED, FAILED
}

/** One row of the unified library: local files and catalog entries
 *  merged, so browsing never waits on the network. */
sealed class LibraryEntry {
    abstract val name: String

    data class Dir(
        override val name: String,
        /** Catalog videos under this folder already on the device. */
        val downloadedCount: Int,
        /** Catalog videos under this folder in total. */
        val totalCount: Int,
        /** Total catalog size under this folder, bytes. */
        val totalSize: Long,
        val isEmpty: Boolean,
    ) : LibraryEntry()

    data class Media(
        override val name: String,
        val relpath: String,
        /** SAF uri when the file is on this device, else null. */
        val localUri: String?,
        val isVideo: Boolean,
        val size: Long,
        val durationMs: Long,
        val state: DownloadState,
        /** 0..1 while queued or downloading, else 0. */
        val progress: Float = 0f,
        val hasThumbnail: Boolean = false,
        val error: String? = null,
    ) : LibraryEntry() {
        val downloaded: Boolean get() = localUri != null
    }
}

/**
 * Merge one folder's local listing with the cached catalog.
 *
 * [childPath] is the folder being shown, relative to the root.
 * [local] is the on-device listing of that folder. [catalog] is the
 * whole cached catalog. [downloads] maps relpath to its queue record
 * for state and progress. Local files absent from the catalog still
 * show (the mirror rule removes them after a catalog refresh; until
 * then they are simply downloaded files). Catalog folders with no
 * local folder yet show as folders so their contents are reachable.
 */
fun mergeFolder(
    childPath: List<String>,
    local: List<BrowseItem>,
    catalog: List<CatalogItem>,
    downloads: Map<String, DownloadRecord>,
    localRelpaths: Set<String>,
    waitingForWifi: (DownloadRecord) -> Boolean,
): List<LibraryEntry> {
    val prefix = if (childPath.isEmpty()) "" else childPath.joinToString("/") + "/"
    val localMedia = local.filterIsInstance<BrowseItem.Media>()
        .associateBy { it.name }
    val localDirs = local.filterIsInstance<BrowseItem.Dir>()
        .associateBy { it.name }

    // Catalog entries directly in this folder, and catalog subfolders.
    val catalogHere = LinkedHashMap<String, CatalogItem>()
    val catalogDirs = LinkedHashMap<String, MutableList<CatalogItem>>()
    for (item in catalog) {
        if (!item.relpath.startsWith(prefix)) continue
        val rest = item.relpath.removePrefix(prefix)
        if (rest.isEmpty()) continue
        val slash = rest.indexOf('/')
        if (slash < 0) {
            catalogHere[rest] = item
        } else {
            catalogDirs.getOrPut(rest.substring(0, slash)) { ArrayList() } += item
        }
    }

    fun stateFor(relpath: String, onDevice: Boolean): Pair<DownloadState, Float> {
        val record = downloads[relpath]
        if (record != null) {
            val progress = if (record.size > 0) {
                (record.bytesDone.toFloat() / record.size).coerceIn(0f, 1f)
            } else 0f
            val state = when (record.status) {
                DownloadStatus.DOWNLOADING -> DownloadState.DOWNLOADING
                DownloadStatus.PAUSED -> DownloadState.PAUSED
                DownloadStatus.FAILED -> DownloadState.FAILED
                DownloadStatus.QUEUED ->
                    if (waitingForWifi(record)) DownloadState.WAITING_WIFI
                    else DownloadState.QUEUED
            }
            return state to progress
        }
        return (if (onDevice) DownloadState.DOWNLOADED
        else DownloadState.UNDOWNLOADED) to 0f
    }

    val dirs = (localDirs.keys + catalogDirs.keys).map { name ->
        val under = catalogDirs[name].orEmpty()
        val downloaded = under.count { it.relpath in localRelpaths }
        LibraryEntry.Dir(
            name = name,
            downloadedCount = downloaded,
            totalCount = under.size,
            totalSize = under.sumOf { it.size },
            isEmpty = under.isEmpty() && (localDirs[name]?.isEmpty ?: true),
        )
    }.sortedBy { it.name.lowercase() }

    val names = (localMedia.keys + catalogHere.keys)
    val media = names.map { name ->
        val relpath = prefix + name
        val localItem = localMedia[name]
        val catalogItem = catalogHere[name]
        val (state, progress) = stateFor(relpath, localItem != null)
        LibraryEntry.Media(
            name = name,
            relpath = relpath,
            localUri = localItem?.uri,
            isVideo = localItem?.isVideo
                ?: com.connor.movieplayer.data.MediaSupport.isVideo(name),
            size = catalogItem?.size?.takeIf { it > 0 } ?: localItem?.size ?: 0L,
            durationMs = catalogItem?.durationMs ?: 0L,
            state = state,
            progress = progress,
            hasThumbnail = catalogItem?.hasThumbnail ?: false,
            error = downloads[relpath]?.error,
        )
    }.sortedBy { it.name.lowercase() }

    return dirs + media
}

/** Human size: "1.1 GB", "640 MB", "12 KB", "900 B". */
fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = "B"
    for (u in units) {
        value /= 1024.0
        unit = u
        if (value < 1024.0) break
    }
    return if (value >= 100) "%.0f %s".format(value, unit)
    else "%.1f %s".format(value, unit)
}

/** The plain not-enough-space message, naming both sizes. */
fun notEnoughSpaceMessage(neededBytes: Long, freeBytes: Long): String =
    "Not enough space: this download needs ${formatSize(neededBytes)} " +
        "and ${formatSize(freeBytes)} is free."
