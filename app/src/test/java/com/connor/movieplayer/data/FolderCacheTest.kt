package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The folder cache behind the Folders tab's cache-first refresh: what
 * it stores, that it survives a fresh instance (it is persisted), the
 * stamp decision that keeps an unchanged folder off the full scan, and
 * the entry cap.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FolderCacheTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun clear() {
        context.getSharedPreferences("movie_folder_cache", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private val items = listOf(
        BrowseItem.Dir("Show A", isEmpty = false),
        BrowseItem.Dir("Empty Dir", isEmpty = true),
        BrowseItem.Media(
            name = "01.mp4",
            uri = "content://docs/tree/root/document/root%2F01.mp4",
            isVideo = true,
            size = 1234L,
            lastModified = 99L,
        ),
        BrowseItem.Media(
            name = "theme.mp3",
            uri = "content://docs/tree/root/document/root%2Ftheme.mp3",
            isVideo = false,
            size = 55L,
            lastModified = 77L,
        ),
    )
    private val stamps = listOf(
        ChildStamp("01.mp4", isDir = false, lastModified = 99L, size = 1234L),
        ChildStamp("Empty Dir", isDir = true, lastModified = 50L, size = 0L),
        ChildStamp("Show A", isDir = true, lastModified = 60L, size = 0L),
        ChildStamp("theme.mp3", isDir = false, lastModified = 77L, size = 55L),
    )

    @Test
    fun `peek is null before any scan and returns the listing after put`() {
        val cache = FolderCache(context)
        val key = FolderCache.key("content://docs/tree/root", emptyList())
        assertNull(cache.peek(key))

        cache.put(key, FolderCache.Entry(items, stamps))
        assertEquals(items, cache.peek(key))
    }

    @Test
    fun `entries persist across cache instances with items and stamps intact`() {
        val key = FolderCache.key("content://docs/tree/root", listOf("Show A"))
        FolderCache(context).put(key, FolderCache.Entry(items, stamps))

        val fresh = FolderCache(context)
        val entry = fresh.entry(key)
        assertEquals(items, entry?.items)
        assertEquals(stamps, entry?.stamps)
    }

    @Test
    fun `entry stored without stamps reads back with null stamps`() {
        val key = FolderCache.key("content://docs/tree/root", emptyList())
        FolderCache(context).put(key, FolderCache.Entry(items, null))

        assertNull(FolderCache(context).entry(key)?.stamps)
        assertEquals(items, FolderCache(context).peek(key))
    }

    @Test
    fun `shouldScan skips only when both stamp lists are known and identical`() {
        assertFalse(FolderCache.shouldScan(stamps, stamps))
        assertFalse(FolderCache.shouldScan(emptyList(), emptyList()))

        assertTrue(FolderCache.shouldScan(null, stamps))
        assertTrue(FolderCache.shouldScan(stamps, null))
        assertTrue(FolderCache.shouldScan(null, null))
        // A child added, removed, or re-stamped all force the scan.
        assertTrue(FolderCache.shouldScan(stamps, stamps.drop(1)))
        assertTrue(FolderCache.shouldScan(stamps, stamps + ChildStamp("new.mp4", false, 1L, 1L)))
        assertTrue(
            FolderCache.shouldScan(
                stamps,
                stamps.map { if (it.name == "Show A") it.copy(lastModified = 61L) else it },
            )
        )
    }

    @Test
    fun `key separates roots and paths`() {
        assertEquals("root|", FolderCache.key("root", emptyList()))
        assertEquals("root|a/b", FolderCache.key("root", listOf("a", "b")))
        assertTrue(
            FolderCache.key("root", listOf("a")) != FolderCache.key("root", listOf("b"))
        )
        assertTrue(
            FolderCache.key("rootA", emptyList()) != FolderCache.key("rootB", emptyList())
        )
    }

    @Test
    fun `cache is capped and evicts the least recently used folder`() {
        val cache = FolderCache(context)
        val keys = (1..FolderCache.MAX_ENTRIES + 1).map { i ->
            FolderCache.key("content://docs/tree/root$i", emptyList())
        }
        for (key in keys) {
            cache.put(key, FolderCache.Entry(items, stamps))
        }
        assertNull(cache.peek(keys.first()))
        assertEquals(items, cache.peek(keys.last()))
        // Eviction reaches the persisted copy too, not just memory.
        assertNull(FolderCache(context).peek(keys.first()))
    }
}
