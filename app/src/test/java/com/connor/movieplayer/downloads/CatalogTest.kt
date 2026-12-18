package com.connor.movieplayer.downloads

import com.connor.movieplayer.data.BrowseItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CatalogTest {

    @Test
    fun parseCatalogReadsItems() {
        val items = parseCatalog(
            """{"movies":[
              {"relpath":"Shows/Example One.mp4","size":1000,
               "durationMs":60000,"thumb":true},
              {"relpath":"Example Two.mkv","size":2000,"duration":90.5}
            ]}"""
        )
        assertEquals(2, items.size)
        assertEquals("Example Two.mkv", items[0].name)
        assertEquals(90500L, items[0].durationMs)
        assertEquals("Shows", items[1].folder)
        assertTrue(items[1].hasThumbnail)
    }

    @Test
    fun parseCatalogDropsUnsafeAndEmptyPaths() {
        val items = parseCatalog(
            """[{"relpath":"../escape.mp4","size":1},
                {"relpath":"","size":1},
                {"path":"ok.mp4","size":3}]"""
        )
        assertEquals(listOf("ok.mp4"), items.map { it.relpath })
    }

    @Test
    fun catalogRoundTripsThroughCacheEncoding() {
        val items = listOf(
            CatalogItem("a/b.mp4", 123L, 456L, true),
            CatalogItem("c.mkv", 0L, 0L, false),
        )
        assertEquals(items.toString(), parseCatalog(encodeCatalog(items)).toString())
    }

    @Test
    fun mergeShowsUndownloadedDownloadedAndFolders() {
        val catalog = listOf(
            CatalogItem("Shows/one.mp4", 100L, 1000L, true),
            CatalogItem("Shows/two.mp4", 200L, 2000L, false),
            CatalogItem("Shows/Deep/three.mp4", 300L, 3000L, false),
            CatalogItem("root.mp4", 400L, 4000L, false),
        )
        val local = listOf(
            BrowseItem.Dir("Shows", isEmpty = false),
            BrowseItem.Media("root.mp4", "uri-root", true, 400L, 1L),
            BrowseItem.Media("local-only.mp4", "uri-hand", true, 50L, 1L),
        )
        val entries = mergeFolder(
            childPath = emptyList(),
            local = local,
            catalog = catalog,
            downloads = mapOf(
                "root.mp4" to DownloadRecord(
                    "root.mp4", 400L, DownloadStatus.DOWNLOADING, 100L
                )
            ),
            localRelpaths = setOf("root.mp4", "Shows/one.mp4"),
            waitingForWifi = { false },
        )
        val dir = entries.filterIsInstance<LibraryEntry.Dir>().single()
        assertEquals("Shows", dir.name)
        assertEquals(1, dir.downloadedCount)
        assertEquals(3, dir.totalCount)
        assertEquals(600L, dir.totalSize)

        val media = entries.filterIsInstance<LibraryEntry.Media>()
            .associateBy { it.name }
        assertEquals(DownloadState.DOWNLOADING, media["root.mp4"]!!.state)
        assertEquals(0.25f, media["root.mp4"]!!.progress, 0.001f)
        // Local-only file: state stays DOWNLOADED pre-refresh.
        val localOnly = media.getValue("local-only.mp4")
        assertTrue(localOnly.state == DownloadState.DOWNLOADED)
    }

    @Test
    fun mergeInsideFolderMarksUndownloadedAndWaiting() {
        val catalog = listOf(
            CatalogItem("Shows/one.mp4", 100L, 1000L, true),
            CatalogItem("Shows/two.mp4", 200L, 2000L, false),
        )
        val entries = mergeFolder(
            childPath = listOf("Shows"),
            local = listOf(
                BrowseItem.Media("one.mp4", "uri-one", true, 100L, 1L)
            ),
            catalog = catalog,
            downloads = mapOf(
                "Shows/two.mp4" to DownloadRecord("Shows/two.mp4", 200L)
            ),
            localRelpaths = setOf("Shows/one.mp4"),
            waitingForWifi = { true },
        )
        val media = entries.filterIsInstance<LibraryEntry.Media>()
            .associateBy { it.name }
        val one = media.getValue("one.mp4")
        assertTrue(one.state == DownloadState.DOWNLOADED)
        val two = media.getValue("two.mp4")
        assertTrue(two.state == DownloadState.WAITING_WIFI)
        assertEquals("Shows/two.mp4", media["two.mp4"]!!.relpath)
    }

    @Test
    fun formatSizeNamesUnits() {
        assertEquals("900 B", formatSize(900))
        assertEquals("1.0 KB", formatSize(1024))
        assertEquals("640 MB", formatSize(640L * 1024 * 1024))
        assertEquals("1.1 GB", formatSize(1181116006L))
    }

    @Test
    fun notEnoughSpaceNamesBothSizes() {
        val message = notEnoughSpaceMessage(2L * 1024 * 1024 * 1024, 500L * 1024 * 1024)
        assertTrue(message.contains("2.0 GB"))
        assertTrue(message.contains("500 MB"))
    }

    @Test
    fun queueRecordsRoundTrip() {
        val records = listOf(
            DownloadRecord("a/b.mp4", 100L, DownloadStatus.PAUSED, 40L, true, null),
            DownloadRecord("c.mp4", 200L, DownloadStatus.FAILED, 0L, false, "HTTP 500"),
        )
        assertEquals(
            records.toString(),
            DownloadQueue.decode(DownloadQueue.encode(records)).toString()
        )
    }
}
