package com.connor.movieplayer.data

import android.content.Context
import com.connor.movieplayer.BrightnessHold
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The settings bundle: parse (format, app-id rejection, scalar
 * coercion), apply (same store writes the settings page uses, the
 * password lands encrypted at rest), and the field-to-section map the
 * summary and per-section probes are driven from.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SettingsImportTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun bundle(fields: String, appId: String = SettingsImport.APP_ID) = """
        {"appId": "$appId", "formatVersion": 1, "fields": {$fields}}
    """.trimIndent()

    @Test
    fun parseValidBundle() {
        val parsed = SettingsImport.parse(
            bundle(
                "\"syncServerUrl\": \"https://db.example.com\"," +
                    "\"syncUsername\": \"movie-player\"," +
                    "\"syncPassword\": \"pw\""
            )
        )
        assertEquals(SettingsImport.APP_ID, parsed.appId)
        assertEquals(1, parsed.formatVersion)
        assertEquals("https://db.example.com", parsed.fields["syncServerUrl"])
        assertEquals("movie-player", parsed.fields["syncUsername"])
        assertEquals("pw", parsed.fields["syncPassword"])
    }

    @Test
    fun wrongAppIsRejectedByName() {
        try {
            SettingsImport.parse(bundle("\"syncServerUrl\": \"x\"", appId = "com.connor.notes"))
            fail("expected WrongAppException")
        } catch (e: WrongAppException) {
            assertEquals("com.connor.notes", e.bundleAppId)
            assertTrue(e.message!!.contains("com.connor.notes"))
        }
    }

    @Test
    fun malformedAndUnversionedFilesAreRefused() {
        for (text in listOf(
            "not json at all",
            "{\"fields\": {}}",
            "{\"appId\": \"${SettingsImport.APP_ID}\"}",
            "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 2, \"fields\": {}}",
            "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1}",
            "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1, \"fields\": " +
                "{\"syncServerUrl\": {\"nested\": true}}}",
        )) {
            try {
                SettingsImport.parse(text)
                fail("expected InvalidBundleException for: $text")
            } catch (expected: InvalidBundleException) {
                // one of the six malformed shapes above
            } catch (wrong: WrongAppException) {
                fail("wrong-app rejection must not fire for: $text")
            }
        }
    }

    @Test
    fun scalarCoercion() {
        val parsed = SettingsImport.parse(
            bundle("\"futureCount\": 3, \"futureFlag\": true, \"futureRatio\": 1.5")
        )
        assertEquals("3", parsed.fields["futureCount"])
        assertEquals("true", parsed.fields["futureFlag"])
        assertEquals("1.5", parsed.fields["futureRatio"])
    }

    @Test
    fun applyWritesTheSameStoreWritesTheSettingsPageUses() {
        val store = SettingsStore(context, PlainCipher())
        val parsed = SettingsImport.parse(
            bundle(
                "\"syncServerUrl\": \"https://db.example.com\"," +
                    "\"syncUsername\": \"movie-player\"," +
                    "\"syncPassword\": \"pw-123\"," +
                    "\"catalogUrl\": \"https://catalog.example.com\"," +
                    "\"agentEndpointUrl\": \"https://agent.example.com/send\"," +
                    "\"agentToken\": \"tok-1\"," +
                    "\"futureField\": \"ignored\""
            )
        )
        val applied = SettingsImport.apply(parsed, store)
        assertEquals(
            listOf(
                "syncServerUrl", "syncUsername", "syncPassword",
                "catalogUrl", "agentEndpointUrl", "agentToken",
            ),
            applied,
        )
        assertEquals("https://db.example.com", store.apiBase)
        assertEquals("movie-player", store.syncUsername)
        assertEquals("pw-123", store.syncPassword)
        assertEquals("https://catalog.example.com", store.catalogUrl)
        assertEquals("https://agent.example.com/send", store.agentUrl)
        assertEquals("tok-1", store.agentToken)
    }

    @Test
    fun importedPasswordIsEncryptedAtRestAndSurvivesARebuild() {
        val store = SettingsStore(context, PlainCipher())
        val parsed = SettingsImport.parse(bundle("\"syncPassword\": \"pw-123\""))
        SettingsImport.apply(parsed, store)

        val raw = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getString("sync_password_enc", null)
        assertTrue("password stored encrypted", raw != null && raw != "pw-123")
        assertEquals("pw-123", store.syncPassword)
        assertNotEquals("pw-123", raw)

        val rebuilt = SettingsStore(context, PlainCipher())
        assertEquals("pw-123", rebuilt.syncPassword)
    }

    @Test
    fun fieldSectionsCoverEveryKnownField() {
        val known = setOf(
            "syncServerUrl", "syncUsername", "syncPassword",
            "catalogUrl", "agentEndpointUrl", "agentToken",
            "brightnessHoldMs",
        )
        assertEquals(known, SettingsImport.FIELD_SECTIONS.keys)
        assertEquals(
            setOf("Playback sync", "Downloads", "Ask agent", "Gestures"),
            SettingsImport.FIELD_SECTIONS.values.toSet(),
        )
    }

    @Test
    fun brightnessHoldImportAppliesClampedAndPersists() {
        val store = SettingsStore(context, PlainCipher())
        assertEquals(BrightnessHold.DEFAULT_MS, store.brightnessHoldMs)

        val parsed = SettingsImport.parse(bundle("\"brightnessHoldMs\": 750"))
        val applied = SettingsImport.apply(parsed, store)
        assertEquals(listOf("brightnessHoldMs"), applied)
        assertEquals(750L, store.brightnessHoldMs)

        // Out-of-range imports clamp the same way the settings page does.
        SettingsImport.apply(
            SettingsImport.parse(bundle("\"brightnessHoldMs\": 99999")),
            store,
        )
        assertEquals(BrightnessHold.MAX_MS, store.brightnessHoldMs)

        // A non-numeric value writes nothing and is not applied.
        val bad = SettingsImport.apply(
            SettingsImport.parse(bundle("\"brightnessHoldMs\": \"soon\"")),
            store,
        )
        assertTrue(bad.isEmpty())
        assertEquals(BrightnessHold.MAX_MS, store.brightnessHoldMs)

        // Persisted: a rebuilt store over the same prefs reads it back.
        val rebuilt = SettingsStore(context, PlainCipher())
        assertEquals(BrightnessHold.MAX_MS, rebuilt.brightnessHoldMs)
    }

    @Test
    fun brightnessHoldRoundTripsThroughExportAndImport() {
        val source = SettingsStore(context, PlainCipher())
        source.setBrightnessHoldMs(750L)

        val exported = SettingsImport.buildBundle(source)
        val parsed = SettingsImport.parse(exported)
        assertEquals("750", parsed.fields["brightnessHoldMs"])

        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val target = SettingsStore(context, PlainCipher())
        assertEquals(BrightnessHold.DEFAULT_MS, target.brightnessHoldMs)

        val applied = SettingsImport.apply(parsed, target)
        assertTrue(applied.contains("brightnessHoldMs"))
        assertEquals(750L, target.brightnessHoldMs)
    }

    @Test
    fun importFiresConnectionChangedForReconfiguration() {
        val store = SettingsStore(context, PlainCipher())
        var fired = 0
        store.onConnectionChanged = { fired++ }
        val parsed = SettingsImport.parse(bundle(
            "\"syncServerUrl\": \"https://db.example.com\"," +
            "\"syncUsername\": \"u\",\"syncPassword\": \"pw\"," +
            "\"catalogUrl\": \"https://cat.example.com\""))
        SettingsImport.apply(parsed, store)
        assertTrue("import must signal reconfiguration", fired > 0)
        assertTrue(store.catalogConfig() != null)
    }
}
