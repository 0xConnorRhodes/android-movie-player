package com.connor.movieplayer.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import com.connor.movieplayer.ui.rootDisplayName
import com.connor.movieplayer.ui.treeIdOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Root naming for file-path roots, mirroring the SAF tree-id derivation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RootNamingFileTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun treeIdOfFileRootIsItsPath() {
        val root = FileRoots.uriFor("/storage/emulated/0/Movies").toString()
        assertEquals("/storage/emulated/0/Movies", treeIdOf(root))
    }

    @Test
    fun displayNameIsLastPathSegment() {
        assertEquals(
            "vidsync",
            rootDisplayName(
                FileRoots.uriFor("/storage/emulated/0/Movies/vidsync").toString()
            ),
        )
    }

    @Test
    fun displayNameOfShallowPathIsItsLastSegment() {
        assertEquals(
            "0",
            rootDisplayName(FileRoots.uriFor("/storage/emulated/0").toString()),
        )
    }

    @Test
    fun safNamingUnchanged() {
        assertEquals(
            "primary:Movies",
            treeIdOf(
                "content://com.android.externalstorage.documents/tree/primary%3AMovies"
            ),
        )
        assertEquals(
            "vidsync",
            rootDisplayName(
                "content://com.android.externalstorage.documents/tree/primary%3AMovies%2Fvidsync"
            ),
        )
    }
}
