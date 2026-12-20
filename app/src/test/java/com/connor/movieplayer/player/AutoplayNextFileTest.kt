package com.connor.movieplayer.player

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import com.connor.movieplayer.data.FileRoots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Autoplay-next for file-path roots: next video in the same folder. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AutoplayNextFileTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @get:Rule
    val tmp = TemporaryFolder()

    private fun uri(path: String) = FileRoots.uriFor(path).toString()

    @Test
    fun nextVideoSkipsAudioWhenCurrentIsVideo() {
        val dir = tmp.newFolder("shows")
        val a = File(dir, "a.mkv"); a.createNewFile()
        val track = File(dir, "b.mp3"); track.createNewFile()
        val c = File(dir, "c.mkv"); c.createNewFile()

        val next = AutoplayNext.resolveNext(context, uri(a.absolutePath))
        assertEquals("c.mkv", next?.name)

        val nextFromB = AutoplayNext.resolveNext(context, uri(track.absolutePath))
        assertEquals("c.mkv", nextFromB?.name)
    }

    @Test
    fun lastVideoHasNoNext() {
        val dir = tmp.newFolder("shows2")
        val only = File(dir, "only.mkv"); only.createNewFile()
        assertNull(AutoplayNext.resolveNext(context, uri(only.absolutePath)))
    }

    @Test
    fun missingFolderHasNoNext() {
        assertNull(
            AutoplayNext.resolveNext(
                context,
                uri(tmp.root.absolutePath + "/nowhere/gone.mkv"),
            )
        )
    }
}
