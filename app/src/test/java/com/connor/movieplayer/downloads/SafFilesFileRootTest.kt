package com.connor.movieplayer.downloads

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import com.connor.movieplayer.data.FileRoots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** File-path roots for the downloads/mirror helpers. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SafFilesFileRootTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun rootDocResolvesFileRoot() {
        val root = FileRoots.uriFor(tmp.newFolder("lib").absolutePath).toString()
        assertEquals(true, SafFiles.rootDoc(context, root)?.isDirectory)
        assertEquals(
            null,
            SafFiles.rootDoc(
                context,
                FileRoots.uriFor(tmp.root.absolutePath + "/missing").toString(),
            ),
        )
    }

    @Test
    fun walkFilesKeysByRelpathUnderFileRoot() {
        val root = tmp.newFolder("lib2")
        File(root, "sub").mkdir()
        File(root, "a.mkv").createNewFile()
        File(root, "sub/b.mp4").createNewFile()
        File(root, "sub/.dot").createNewFile()

        val walked = SafFiles.walkFiles(context, FileRoots.uriFor(root.absolutePath).toString())
        // Every file, dotfiles included — the mirror rule covers all files,
        // same as the SAF walk.
        assertEquals(setOf("a.mkv", "sub/b.mp4", "sub/.dot"), walked.keys)
        assertEquals(
            root.absolutePath + "/sub/b.mp4",
            walked["sub/b.mp4"]?.path,
        )
        assertEquals(
            setOf("a.mkv", "sub/b.mp4"),
            SafFiles.localMediaRelpaths(
                context, FileRoots.uriFor(root.absolutePath).toString(),
            ),
        )
    }

    @Test
    fun existsAndDeleteWorkThroughFileRoot() {
        val root = FileRoots.uriFor(tmp.newFolder("lib3").absolutePath).toString()
        val target = File(tmp.root, "lib3/sub/x.mkv")
        target.parentFile?.mkdirs()
        target.createNewFile()

        assertTrue(SafFiles.exists(context, root, "sub/x.mkv"))
        assertTrue(SafFiles.delete(context, root, "sub/x.mkv"))
        assertEquals(false, target.exists())
    }

    @Test
    fun relpathOfMapsFileUrisUnderFileRoot() {
        val root = FileRoots.uriFor(tmp.newFolder("lib4").absolutePath).toString()
        val file = FileRoots.uriFor(tmp.root.absolutePath + "/lib4/n/v.mkv").toString()
        assertEquals("n/v.mkv", SafFiles.relpathOf(root, file))
    }
}
