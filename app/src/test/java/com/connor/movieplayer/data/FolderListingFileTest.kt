package com.connor.movieplayer.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import androidx.documentfile.provider.DocumentFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * FolderListing against file-path roots: same output shape (dirs sorted
 * before files, both case-insensitive by name), dot-skip, non-media skip,
 * empty-folder detection, change stamps, and the recursive New-tab walk.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FolderListingFileTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun doc(path: String): DocumentFile =
        DocumentFile.fromFile(File(path))

    private fun listing(path: String) =
        FolderListing.list(context, FileRoots.uriFor(path), doc(path))

    private fun stamps(path: String) =
        FolderListing.childStamps(context, FileRoots.uriFor(path), doc(path))

    @Test
    fun listsDirsThenMediaCaseInsensitiveSorted() {
        val root = tmp.newFolder("Movies")
        File(root, "zeta.mp4").createNewFile()
        File(root, "Alpha").mkdir()
        File(root, "beta.MKV").createNewFile()
        File(root, ".hidden").mkdir()
        File(root, "notes.txt").createNewFile()

        val items = listing(root.absolutePath)
        assertEquals("Alpha", items.first().name)
        assertTrue(items.first() is BrowseItem.Dir)
        assertEquals(
            listOf("beta.MKV", "zeta.mp4"),
            items.filterIsInstance<BrowseItem.Media>().map { it.name },
        )
    }

    @Test
    fun mediaUrisAreFilePaths() {
        val root = tmp.newFolder("Movies2")
        val f = File(root, "b.mkv")
        f.createNewFile()
        val media = listing(root.absolutePath).filterIsInstance<BrowseItem.Media>().single()
        assertEquals(f.absolutePath, android.net.Uri.parse(media.uri).path)
        assertTrue(media.isVideo)
        assertEquals(f.length(), media.size)
        assertEquals(f.lastModified(), media.lastModified)
    }

    @Test
    fun emptyAndDotOnlySubfoldersAreMarkedEmpty() {
        val root = tmp.newFolder("Movies3")
        File(root, "empty").mkdir()
        File(root, ".stfolder").mkdir()
        File(root, "synced").mkdir()
        File(root, "synced/v.mkv").createNewFile()

        // Dot-dirs are skipped entirely, as in the SAF listing.
        val dirs = listing(root.absolutePath).filterIsInstance<BrowseItem.Dir>()
        val byName = dirs.associateBy { it.name }
        assertEquals(setOf("empty", "synced"), byName.keys)
        assertEquals(true, byName["empty"]?.isEmpty)
        assertEquals(false, byName["synced"]?.isEmpty)
    }

    @Test
    fun unreadableFolderReportsRawError() {
        val root = tmp.newFolder("Movies4")
        val missing = File(root, "gone")
        val result = FolderListing.listFile(missing)
        assertTrue(result.items.isEmpty())
        assertNotNull(result.error)
        assertTrue(result.error!!.contains(missing.absolutePath))
        assertTrue(listing(missing.absolutePath).isEmpty())
    }

    @Test
    fun stampsMatchChildrenAndFailAsNull() {
        val root = tmp.newFolder("Movies5")
        File(root, "a.mp4").createNewFile()
        File(root, "sub").mkdir()
        File(root, ".dot").mkdir()
        File(root, "skip.txt").createNewFile()

        val s = stamps(root.absolutePath)!!
        assertEquals(listOf("a.mp4", "sub"), s.map { it.name })
        assertEquals(listOf(false, true), s.map { it.isDir })
        assertFalse(s[0].isDir)
        assertNull(stamps(File(root, "gone").absolutePath))
    }

    @Test
    fun recursiveWalkFindsNestedMediaSkippingDotsAndParts() {
        val root = tmp.newFolder("Movies6")
        File(root, "sub/nested").mkdirs()
        File(root, "sub/one.mkv").createNewFile()
        File(root, "sub/nested/two.mp4").createNewFile()
        File(root, "sub/.stfolder").mkdir()
        File(root, ".part").mkdir()
        File(root, "downloading.mkv.part").createNewFile()
        File(root, "song.mp3").createNewFile()

        val media = FolderListing.listMediaRecursive(
            context,
            FileRoots.uriFor(root.absolutePath),
            doc(root.absolutePath),
        )
        val byName = media.associateBy { it.name }
        assertEquals(setOf("song.mp3", "one.mkv", "two.mp4"), byName.keys)
        assertFalse(byName["song.mp3"]!!.isVideo)
        assertTrue(byName["one.mkv"]!!.isVideo)
        assertTrue(byName["two.mp4"]!!.isVideo)
    }
}
