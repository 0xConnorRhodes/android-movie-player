package com.connor.movieplayer.net

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** The share-log file decision: the events file is shared only when
 *  it actually exists; nothing is fabricated and a lone rotated file
 *  does not count as shareable. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class TelemetryEventsFileTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun returnsCurrentFileWhenItExists() {
        val base = tmp.newFolder("base")
        val writer = TelemetryLogWriter(File(base, Telemetry.TELEMETRY_DIR))
        writer.append(listOf("""{"type":"e1"}"""))

        val f = Telemetry.shareableEventsFile(base)
        assertEquals(
            File(File(base, Telemetry.TELEMETRY_DIR), TelemetryLogWriter.CURRENT_NAME).absolutePath,
            f?.absolutePath,
        )
        assertTrue(f?.isFile == true)
    }

    @Test
    fun missingFileStaysNullAndCreatesNothing() {
        val base = tmp.newFolder("base")
        assertNull(Telemetry.shareableEventsFile(base))
        // The null is not a fabricated empty file: nothing appeared.
        val telemetryDir = File(base, Telemetry.TELEMETRY_DIR)
        assertFalse(telemetryDir.exists())
    }

    @Test
    fun loneRotatedFileIsNotShareable() {
        val base = tmp.newFolder("base")
        val dir = File(base, Telemetry.TELEMETRY_DIR)
        dir.mkdirs()
        File(dir, TelemetryLogWriter.ROTATED_NAME).writeText("{\"type\":\"old\"}\n")
        assertNull(Telemetry.shareableEventsFile(base))
    }

    @Test
    fun directoryNamedLikeTheFileIsNotShareable() {
        val base = tmp.newFolder("base")
        File(File(base, Telemetry.TELEMETRY_DIR), TelemetryLogWriter.CURRENT_NAME).mkdirs()
        assertNull(Telemetry.shareableEventsFile(base))
    }

    @Test
    fun emptyAppendStillMeansNoShareableFile() {
        val base = tmp.newFolder("base")
        TelemetryLogWriter(File(base, Telemetry.TELEMETRY_DIR)).append(emptyList())
        assertNull(Telemetry.shareableEventsFile(base))
    }
}
