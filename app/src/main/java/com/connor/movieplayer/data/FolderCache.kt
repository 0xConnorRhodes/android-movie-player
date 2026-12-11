package com.connor.movieplayer.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last known listing of each browsed folder, persisted across
 * process death, with the [ChildStamp] list the listing was computed
 * from. The Folders tab renders [peek] on its first frame — no spinner
 * while a scan runs — and a background refresh only pays for the full
 * [FolderListing.list] when [shouldScan] says the folder's stamps
 * moved; an unchanged folder is a single projected query, never a
 * rescan.
 *
 * Entries live in SharedPreferences as one JSON string per folder key
 * (see [key]); the in-memory map is a read-through cache over them.
 * Capped at [MAX_ENTRIES] folders, least recently used evicted.
 */
class FolderCache(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("movie_folder_cache", Context.MODE_PRIVATE)

    data class Entry(
        val items: List<BrowseItem>,
        /** Stamps the listing was computed from; null when unknown (a
         *  stamp query failed), which always forces a rescan. */
        val stamps: List<ChildStamp>?,
    )

    private val memory = object : LinkedHashMap<String, Entry>(
        MAX_ENTRIES, 0.75f, /* accessOrder = */ true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Entry>,
        ): Boolean = size > MAX_ENTRIES
    }

    @Synchronized
    fun entry(key: String): Entry? {
        memory[key]?.let { return it }
        val raw = prefs.getString(key, null) ?: return null
        val parsed = runCatching { decode(raw) }.getOrNull() ?: return null
        memory[key] = parsed
        return parsed
    }

    /** The cached listing for [key], or null when never scanned. */
    fun peek(key: String): List<BrowseItem>? = entry(key)?.items

    @Synchronized
    fun put(key: String, entry: Entry) {
        val evicted = if (key !in memory && memory.size >= MAX_ENTRIES) {
            memory.keys.firstOrNull()
        } else {
            null
        }
        memory[key] = entry
        prefs.edit {
            putString(key, encode(entry))
            if (evicted != null) remove(evicted)
        }
    }

    companion object {
        const val MAX_ENTRIES = 32

        /** Cache key for one browsed folder: its grant plus path. */
        fun key(rootUri: String, childPath: List<String>): String =
            rootUri + "|" + childPath.joinToString("/")

        /**
         * The cheap-check decision: scan unless both stamp lists are
         * known and identical. A null on either side (never stamped, or
         * the stamp query failed) means the listing cannot be proven
         * current, so scan.
         */
        fun shouldScan(cached: List<ChildStamp>?, fresh: List<ChildStamp>?): Boolean =
            cached == null || fresh == null || cached != fresh

        private fun encode(entry: Entry): String {
            val items = JSONArray()
            for (item in entry.items) {
                val o = JSONObject()
                when (item) {
                    is BrowseItem.Dir -> {
                        o.put("dir", true)
                        o.put("name", item.name)
                        o.put("empty", item.isEmpty)
                    }
                    is BrowseItem.Media -> {
                        o.put("dir", false)
                        o.put("name", item.name)
                        o.put("uri", item.uri)
                        o.put("video", item.isVideo)
                        o.put("size", item.size)
                        o.put("mod", item.lastModified)
                    }
                }
                items.put(o)
            }
            val stamps = entry.stamps?.let { list ->
                JSONArray().apply {
                    for (s in list) {
                        put(
                            JSONObject()
                                .put("name", s.name)
                                .put("dir", s.isDir)
                                .put("mod", s.lastModified)
                                .put("size", s.size)
                        )
                    }
                }
            }
            return JSONObject()
                .put("items", items)
                .put("stamps", stamps ?: JSONObject.NULL)
                .toString()
        }

        private fun decode(raw: String): Entry {
            val root = JSONObject(raw)
            val itemsJson = root.getJSONArray("items")
            val items = ArrayList<BrowseItem>(itemsJson.length())
            for (i in 0 until itemsJson.length()) {
                val o = itemsJson.getJSONObject(i)
                if (o.getBoolean("dir")) {
                    items += BrowseItem.Dir(
                        name = o.getString("name"),
                        isEmpty = o.getBoolean("empty"),
                    )
                } else {
                    items += BrowseItem.Media(
                        name = o.getString("name"),
                        uri = o.getString("uri"),
                        isVideo = o.getBoolean("video"),
                        size = o.getLong("size"),
                        lastModified = o.getLong("mod"),
                    )
                }
            }
            val stamps = if (root.isNull("stamps")) {
                null
            } else {
                val arr = root.getJSONArray("stamps")
                val list = ArrayList<ChildStamp>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list += ChildStamp(
                        name = o.getString("name"),
                        isDir = o.getBoolean("dir"),
                        lastModified = o.getLong("mod"),
                        size = o.getLong("size"),
                    )
                }
                list
            }
            return Entry(items, stamps)
        }
    }
}
