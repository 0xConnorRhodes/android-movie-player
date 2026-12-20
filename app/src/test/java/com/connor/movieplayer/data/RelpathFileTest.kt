package com.connor.movieplayer.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Relpath for file-path roots: the same relpath keying sync uses for SAF
 * trees (document id minus root document id), applied to file paths (path
 * minus root path).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RelpathFileTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val tmp = TemporaryFolder()

    private val rootDir by lazy { tmp.newFolder("Movies") }

    private fun root(): String = FileRoots.uriFor(rootDir.absolutePath).toString()

    @Test
    fun relpathOfNestedFileIsPathUnderRoot() {
        val root = root()
        val file = FileRoots.uriFor(
            rootDir.absolutePath + "/vidsync/x.mkv"
        ).toString()
        assertEquals("vidsync/x.mkv", Relpath.of(root, file))
    }

    @Test
    fun relpathOfRootItselfIsEmpty() {
        assertEquals("", Relpath.of(root(), root()))
    }

    @Test
    fun relpathOfOutsideRootIsNull() {
        val root = root()
        val outside = FileRoots.uriFor(
            tmp.root.absolutePath + "/Elsewhere/x.mkv"
        ).toString()
        assertNull(Relpath.of(root, outside))
    }
    @Test
    fun relpathOfNonFileUriUnderFileRootIsNull() {
        val root = root()
        assertNull(
            Relpath.of(
                root,
                "content://com.android.externalstorage.documents/document/primary%3AMovies%2Fx.mkv",
            )
        )
    }

    @Test
    fun safRootWithFileUriIsNull() {
        assertNull(
            Relpath.of(
                "content://com.android.externalstorage.documents/tree/primary%3AMovies",
                FileRoots.uriFor(rootDir.absolutePath + "/x.mkv").toString(),
            )
        )
    }

    @Test
    fun uriForBuildsNestedFileUri() {
        val root = root()
        val uri = Relpath.uriFor(root, "vidsync/x.mkv")!!
        assertEquals("file", uri.scheme)
        assertEquals(tmp.root.absolutePath + "/Movies/vidsync/x.mkv", uri.path)
    }

    @Test
    fun uriForRoundTripsThroughOf() {
        val root = root()
        for (relpath in listOf("a.mkv", "sub/b.mp4", "deep/nest/c.webm")) {
            assertEquals(relpath, Relpath.of(root, Relpath.uriFor(root, relpath).toString()))
        }
    }

    @Test
    fun uriForRejectsTraversalAndAbsolute() {
        val root = root()
        assertNull(Relpath.uriFor(root, "../escape.mkv"))
        assertNull(Relpath.uriFor(root, "/etc/escape.mkv"))
        assertNull(Relpath.uriFor(root, "sub/../../escape.mkv"))
    }
}
