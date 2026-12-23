package com.connor.movieplayer.net

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class TelemetryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** The directory telemetry must live in: external files first. */
    private val baseDir: File
        get() = context.getExternalFilesDir(null) ?: context.filesDir
    private val eventsFile: File get() = File(baseDir, "telemetry/events.jsonl")
    private val crashFile: File get() = File(baseDir, "last_crash.json")

    private val legacyEventsFile: File get() = File(context.filesDir, "telemetry/events.jsonl")
    private val legacyRotatedFile: File get() = File(context.filesDir, "telemetry/events.1.jsonl")
    private val legacyCrashFile: File get() = File(context.filesDir, "last_crash.json")

    @Before
    fun setUp() {
        File(baseDir, "telemetry").deleteRecursively()
        crashFile.delete()
        File(context.filesDir, "telemetry").deleteRecursively()
        legacyCrashFile.delete()
    }

    @Test
    fun toggleOffWritesNothing() {
        val telemetry = Telemetry(context) { false }

        telemetry.event("evt", mapOf("a" to 1))
        telemetry.flushNow()
        assertFalse(eventsFile.exists())

        telemetry.reportCrash(Thread.currentThread(), RuntimeException("boom"))
        assertFalse(crashFile.exists())
    }

    @Test
    fun toggleOnWritesJsonlEventsAndCrashFile() {
        val telemetry = Telemetry(context) { true }

        telemetry.event("evt_on", mapOf("k" to "v"))
        telemetry.flushNow()
        assertTrue(eventsFile.exists())
        val lines = eventsFile.readLines()
        assertEquals(1, lines.size)
        val doc = JSONObject(lines[0])
        assertEquals("evt_on", doc.getString("type"))
        assertEquals("v", doc.getJSONObject("payload").getString("k"))

        telemetry.reportCrash(Thread.currentThread(), RuntimeException("boom"))
        assertTrue(crashFile.exists())
        val crash = JSONObject(crashFile.readText())
        assertEquals("crash", crash.getString("type"))
        assertEquals(
            "java.lang.RuntimeException",
            crash.getJSONObject("payload").getString("exception"),
        )
    }

    @Test
    fun liveToggleFlipStartsWriting() {
        var on = false
        val telemetry = Telemetry(context) { on }

        telemetry.event("before_flip")
        telemetry.flushNow()
        assertFalse(eventsFile.exists())

        on = true
        telemetry.event("after_flip")
        telemetry.flushNow()
        assertTrue(eventsFile.exists())
        assertEquals("after_flip", JSONObject(eventsFile.readLines()[0]).getString("type"))
    }

    @Test
    fun filesLandInExternalFilesDirNotInternalStorage() {
        // Robolectric provides an external files dir for the test
        // context; when it does, that is where the files must go, and
        // nothing may be written to the internal location.
        val external = context.getExternalFilesDir(null) ?: return
        assertEquals(external, baseDir)

        val telemetry = Telemetry(context) { true }
        telemetry.event("evt_external")
        telemetry.flushNow()
        telemetry.reportCrash(Thread.currentThread(), RuntimeException("boom"))

        assertTrue(File(external, "telemetry/events.jsonl").exists())
        assertTrue(File(external, "last_crash.json").exists())
        assertFalse(legacyEventsFile.exists())
        assertFalse(legacyCrashFile.exists())
    }

    @Test
    fun migrationCopiesLegacyCrashAndEventsToExternalDir() {
        legacyCrashFile.parentFile?.mkdirs()
        legacyCrashFile.writeText("""{"type":"crash","legacy":true}""")
        legacyEventsFile.parentFile?.mkdirs()
        legacyEventsFile.writeText("{\"type\":\"old_event\"}\n")
        legacyRotatedFile.writeText("{\"type\":\"older_event\"}\n")
        assertFalse(crashFile.exists())
        assertFalse(eventsFile.exists())

        // Construction is the first run after the update. Migration
        // runs even with logging off, so a pre-update crash is not
        // stranded behind the toggle.
        Telemetry(context) { false }

        assertTrue(crashFile.exists())
        assertEquals("""{"type":"crash","legacy":true}""", crashFile.readText())
        assertTrue(eventsFile.exists())
        assertEquals("{\"type\":\"old_event\"}", eventsFile.readLines()[0])
        val rotated = File(baseDir, "telemetry/events.1.jsonl")
        assertTrue(rotated.exists())
        assertEquals("{\"type\":\"older_event\"}", rotated.readLines()[0])
    }

    @Test
    fun migrationDoesNotOverwriteFilesAlreadyInExternalDir() {
        crashFile.parentFile?.mkdirs()
        crashFile.writeText("""{"type":"crash","current":true}""")
        legacyCrashFile.writeText("""{"type":"crash","legacy":true}""")

        Telemetry(context) { false }

        assertEquals("""{"type":"crash","current":true}""", crashFile.readText())
    }
}
