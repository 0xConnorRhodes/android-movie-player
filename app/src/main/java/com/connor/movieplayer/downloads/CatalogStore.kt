package com.connor.movieplayer.downloads

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.edit
import com.connor.movieplayer.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * The cached server catalog plus refresh and the mirror rule.
 *
 * The cache renders instantly and offline. Refresh runs in the
 * background on app open and on pull-to-refresh. Only a completed
 * fetch replaces the cache and applies the mirror rule: every file
 * in the root absent from the catalog is deleted from the device,
 * however it got there, hand-copied files included. There is no
 * empty-catalog guard; the catalog is the truth, even when empty.
 * A failed or offline refresh deletes nothing, because there is no
 * catalog then. The mirror applies only while the per-device
 * show-undownloaded setting is on (the selective-downloads mode);
 * a device that syncs the whole folder never mirror-deletes.
 */
class CatalogStore(
    context: Context,
    private val api: CatalogApi,
    private val settings: SettingsStore,
    private val rootProvider: () -> String?,
    private val downloads: () -> DownloadQueue?,
    private val onLocalChanged: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext
        .getSharedPreferences("movie_catalog", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _items = MutableStateFlow(loadCache())
    val items: StateFlow<List<CatalogItem>> = _items

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** Raw error from the last failed refresh, null after a success. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    /** Bumped whenever local files change (download finished, mirror
     *  deletion, remove download) so listings re-read the disk. */
    private val _localRevision = MutableStateFlow(0)
    val localRevision: StateFlow<Int> = _localRevision

    fun clearError() { _lastError.value = null }

    fun bumpLocalRevision() {
        _localRevision.value += 1
    }

    fun itemFor(relpath: String): CatalogItem? =
        _items.value.firstOrNull { it.relpath == relpath }

    /** Background refresh; safe to call on every app open. */
    fun refreshInBackground() {
        scope.launch { refresh() }
    }

    /**
     * Fetch the catalog, replace the cache, apply the mirror rule.
     * Returns the number of local files mirror-deleted, or -1 when
     * the fetch failed (cache kept, nothing deleted).
     */
    suspend fun refresh(): Int {
        if (!settings.showUndownloaded) return 0
        if (settings.catalogConfig() == null) {
            _lastError.value =
                "Catalog server is not set up: enter the catalog " +
                    "server URL and your sync username and password " +
                    "in Settings."
            return -1
        }
        if (_refreshing.value) return 0
        _refreshing.value = true
        try {
            val fetched = api.fetchCatalog()
            _items.value = fetched
            prefs.edit {
                putString(KEY_CACHE, encodeCatalog(fetched))
                putLong(KEY_REFRESHED_AT, System.currentTimeMillis())
            }
            _lastError.value = null
            val deleted = withContext(Dispatchers.IO) { applyMirror(fetched) }
            if (deleted > 0) {
                bumpLocalRevision()
                onLocalChanged()
            }
            return deleted
        } catch (e: Exception) {
            _lastError.value = e.toString()
            return -1
        } finally {
            _refreshing.value = false
        }
    }

    /**
     * Delete every local file absent from [catalog]. Partials of
     * queued downloads whose target is still in the catalog are
     * kept; everything else goes, hand-copied files included.
     */
    private fun applyMirror(catalog: List<CatalogItem>): Int {
        val root = rootProvider() ?: return 0
        val catalogPaths = catalog.map { it.relpath }.toSet()
        val queued = downloads()?.records?.value
            ?.map { it.relpath }?.toSet().orEmpty()
        val local = SafFiles.walkFiles(appContext, root)
        var deleted = 0
        for ((relpath, uri) in local) {
            if (relpath in catalogPaths) continue
            if (relpath.endsWith(SafFiles.PART_SUFFIX)) {
                val target = relpath.removeSuffix(SafFiles.PART_SUFFIX)
                if (target in catalogPaths && target in queued) continue
            }
            val ok = runCatching {
                androidx.documentfile.provider.DocumentFile
                    .fromSingleUri(appContext, uri)?.delete()
            }.getOrDefault(false) == true
            if (ok) deleted++
        }
        // Queue records for videos the server no longer has are dead.
        val queue = downloads()
        if (queue != null) {
            for (record in queue.records.value) {
                if (record.relpath !in catalogPaths) {
                    queue.forget(record.relpath)
                }
            }
        }
        return deleted
    }

    /**
     * Remove download: free the device copy, keep the server copy
     * and the catalog entry. True when the file is gone.
     */
    suspend fun removeDownload(relpath: String): Boolean =
        withContext(Dispatchers.IO) {
            val root = rootProvider() ?: return@withContext false
            val ok = SafFiles.delete(appContext, root, relpath)
            if (ok) {
                bumpLocalRevision()
                onLocalChanged()
            }
            ok
        }

    /**
     * Delete everywhere: server copy first (a failure keeps the
     * local copy and throws the raw error), then the local copy,
     * then a catalog refresh so the entry disappears.
     */
    suspend fun deleteEverywhere(relpath: String) {
        api.deleteFile(relpath)
        downloads()?.forget(relpath)
        withContext(Dispatchers.IO) {
            rootProvider()?.let { root ->
                SafFiles.delete(appContext, root, relpath)
                SafFiles.delete(appContext, root, relpath + SafFiles.PART_SUFFIX)
            }
        }
        bumpLocalRevision()
        onLocalChanged()
        refresh()
    }

    // --- Thumbnails (cached on device, shown offline) ---

    private val thumbnailDir: File
        get() = File(appContext.cacheDir, "catalog-thumbnails")
            .apply { mkdirs() }

    private fun thumbnailFile(relpath: String): File {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(relpath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(thumbnailDir, "$hash.jpg")
    }

    /** Cached thumbnail bitmap, fetching and caching on first use.
     *  Null when the server has none or the fetch fails offline. */
    suspend fun thumbnail(relpath: String): Bitmap? = withContext(Dispatchers.IO) {
        val file = thumbnailFile(relpath)
        if (file.isFile && file.length() > 0) {
            return@withContext BitmapFactory.decodeFile(file.path)
        }
        val bytes = runCatching { api.fetchThumbnail(relpath) }.getOrNull()
            ?: return@withContext null
        runCatching { file.writeBytes(bytes) }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun loadCache(): List<CatalogItem> {
        val raw = prefs.getString(KEY_CACHE, null) ?: return emptyList()
        return runCatching { parseCatalog(raw) }.getOrDefault(emptyList())
    }

    companion object {
        private const val KEY_CACHE = "catalog_cache"
        private const val KEY_REFRESHED_AT = "catalog_refreshed_at"
    }
}
