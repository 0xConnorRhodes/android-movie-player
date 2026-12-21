package com.connor.movieplayer.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The New and Downloaded tab lists. New carries every file in the
 * server catalog whether or not this device has it, with the
 * undownloaded state on rows the device lacks; Downloaded carries
 * only on-device files. Both are newest first: server mtime for
 * catalog files, filesystem mtime for local-only files.
 */
@RunWith(RobolectricTestRunner::class)
class CatalogNewTabTest {

    private val neverWait: (DownloadRecord) -> Boolean = { false }

    private fun record(
        relpath: String,
        status: DownloadStatus,
        bytesDone: Long = 0,
        size: Long = 100,
    ) = DownloadRecord(relpath, size, status, bytesDone)

    @Test
    fun serverFileNotOnDeviceShowsInNewAsUndownloaded() {
        val catalog = listOf(
            CatalogItem("Shows/new.mp4", 100L, 60_000L, false, mtimeMs = 5_000L)
        )
        val newTab = newTabFiles(catalog, emptyMap(), emptyMap(), neverWait)
        assertEquals(1, newTab.size)
        val row = newTab[0]
        assertEquals("Shows/new.mp4", row.relpath)
        assertEquals(DownloadState.UNDOWNLOADED, row.state)
        assertNull(row.localUri)
        assertEquals(5_000L, row.addedMs)
        assertTrue(!row.downloaded)
    }

    @Test
    fun serverFileNotOnDeviceIsAbsentFromDownloaded() {
        val catalog = listOf(
            CatalogItem("Shows/new.mp4", 100L, 0L, false, mtimeMs = 5_000L)
        )
        assertTrue(downloadedTabFiles(catalog, emptyMap(), emptyMap(), neverWait).isEmpty())
    }

    @Test
    fun downloadedFileShowsInDownloadedWithItsLocalUri() {
        val catalog = listOf(
            CatalogItem("Shows/new.mp4", 100L, 0L, false, mtimeMs = 5_000L)
        )
        val local = mapOf(
            "Shows/new.mp4" to LocalMediaFile("uri-new", 100L, 9_000L)
        )
        val downloaded = downloadedTabFiles(catalog, local, emptyMap(), neverWait)
        assertEquals(listOf("Shows/new.mp4"), downloaded.map { it.relpath })
        assertEquals(DownloadState.DOWNLOADED, downloaded[0].state)
        assertEquals("uri-new", downloaded[0].localUri)
        // The same file stays visible in New, now as downloaded.
        val newTab = newTabFiles(catalog, local, emptyMap(), neverWait)
        assertEquals(DownloadState.DOWNLOADED, newTab[0].state)
    }

    @Test
    fun downloadMovesRowFromNewOnlyToBothTabs() {
        // The full direction scenario: a server file the device lacks
        // is New-only, then appears in Downloaded once its bytes land.
        val catalog = listOf(
            CatalogItem("Shows/new.mp4", 100L, 0L, false, mtimeMs = 5_000L)
        )
        assertTrue(downloadedTabFiles(catalog, emptyMap(), emptyMap(), neverWait).isEmpty())
        val local = mapOf(
            "Shows/new.mp4" to LocalMediaFile("uri-new", 100L, 6_000L)
        )
        assertEquals(
            listOf("Shows/new.mp4"),
            downloadedTabFiles(catalog, local, emptyMap(), neverWait)
                .map { it.relpath },
        )
    }

    @Test
    fun orderingIsNewestFirstByServerMtime() {
        val catalog = listOf(
            CatalogItem("a/older.mp4", 1L, 0L, false, mtimeMs = 1_000L),
            CatalogItem("b/newest.mp4", 1L, 0L, false, mtimeMs = 9_000L),
            CatalogItem("c/middle.mp4", 1L, 0L, false, mtimeMs = 5_000L),
        )
        val newTab = newTabFiles(catalog, emptyMap(), emptyMap(), neverWait)
        assertEquals(
            listOf("b/newest.mp4", "c/middle.mp4", "a/older.mp4"),
            newTab.map { it.relpath },
        )
    }

    @Test
    fun localOnlyFileSortsByItsOwnMtimeAmongCatalogFiles() {
        val catalog = listOf(
            CatalogItem("catalog/older.mp4", 1L, 0L, false, mtimeMs = 2_000L),
            CatalogItem("catalog/newer.mp4", 1L, 0L, false, mtimeMs = 8_000L),
        )
        val local = mapOf(
            "catalog/older.mp4" to LocalMediaFile("uri-a", 1L, 3_000L),
            "hand-copied.mp4" to LocalMediaFile("uri-hand", 1L, 6_000L),
        )
        val newTab = newTabFiles(catalog, local, emptyMap(), neverWait)
        assertEquals(
            listOf("catalog/newer.mp4", "hand-copied.mp4", "catalog/older.mp4"),
            newTab.map { it.relpath },
        )
        // The hand-copied file counts as downloaded (this device has
        // it) and lands in Downloaded; it is not on the server.
        val downloaded = downloadedTabFiles(catalog, local, emptyMap(), neverWait)
        assertEquals(
            listOf("hand-copied.mp4", "catalog/older.mp4"),
            downloaded.map { it.relpath },
        )
        assertEquals(DownloadState.DOWNLOADED, downloaded[0].state)
    }

    @Test
    fun activeDownloadStatesSurfaceInNewWithProgress() {
        val catalog = listOf(
            CatalogItem("q.mp4", 100L, 0L, false),
            CatalogItem("d.mp4", 100L, 0L, false),
            CatalogItem("w.mp4", 100L, 0L, false),
            CatalogItem("f.mp4", 100L, 0L, false),
        )
        val records = listOf(
            record("q.mp4", DownloadStatus.QUEUED),
            record("d.mp4", DownloadStatus.DOWNLOADING, bytesDone = 25),
            record("w.mp4", DownloadStatus.QUEUED),
            record("f.mp4", DownloadStatus.FAILED),
        )
        val wifiWait: (DownloadRecord) -> Boolean = { it.relpath == "w.mp4" }
        val rows = newTabFiles(
            catalog,
            emptyMap(),
            records.associateBy { it.relpath },
            wifiWait,
        ).associateBy { it.relpath }
        assertEquals(DownloadState.QUEUED, rows.getValue("q.mp4").state)
        assertEquals(DownloadState.DOWNLOADING, rows.getValue("d.mp4").state)
        assertEquals(0.25f, rows.getValue("d.mp4").progress, 0.001f)
        assertEquals(DownloadState.WAITING_WIFI, rows.getValue("w.mp4").state)
        assertEquals(DownloadState.FAILED, rows.getValue("f.mp4").state)
        // None of the in-flight rows are downloaded yet.
        assertTrue(downloadedTabFiles(
            catalog, emptyMap(), records.associateBy { it.relpath }, wifiWait,
        ).isEmpty())
    }

    @Test
    fun finishedQueuedRecordDoesNotHideALandedFile() {
        // A record can outlive its file (a failed attempt whose retry
        // already landed): the file on device is the downloaded truth.
        val catalog = listOf(CatalogItem("x.mp4", 100L, 0L, false))
        val local = mapOf("x.mp4" to LocalMediaFile("uri-x", 100L, 1L))
        val records = listOf(record("x.mp4", DownloadStatus.FAILED, bytesDone = 10))
        val rows = newTabFiles(
            catalog, local, records.associateBy { it.relpath }, neverWait,
        )
        assertEquals(DownloadState.FAILED, rows[0].state)
        assertEquals("uri-x", rows[0].localUri)
    }

    @Test
    fun parseReadsServerMtimeSecondsAsMsAndRoundTrips() {
        val items = parseCatalog(
            """{"movies":[
              {"relpath":"Shows/Example.mp4","size":10,
               "durationMs":1000,"thumb":false,"mtime":1700000000}
            ]}"""
        )
        assertEquals(listOf(1_700_000_000_000L), items.map { it.mtimeMs })
        // The on-device cache keeps the same seconds unit.
        assertEquals(items, parseCatalog(encodeCatalog(items)))
        // A cache from before mtime existed parses with 0.
        assertEquals(
            listOf(0L),
            parseCatalog(
                """{"movies":[{"relpath":"a.mp4","size":1,
                   "durationMs":0,"thumb":false}]}"""
            ).map { it.mtimeMs },
        )
    }
}
