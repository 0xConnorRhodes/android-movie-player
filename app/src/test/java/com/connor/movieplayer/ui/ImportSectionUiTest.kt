package com.connor.movieplayer.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.ImportSectionResult
import com.connor.movieplayer.data.PlainCipher
import com.connor.movieplayer.data.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The import section (rung 1): a pending bundle is summarized with
 * field names only, nothing is written before the one approval tap,
 * the apply uses the same store the settings page writes, the
 * per-section probe outcomes come back verbatim, and another app's
 * bundle is refused before any approval is offered.
 */
// A bare Application: the section takes the SettingsStore as a
// parameter and a fake tester, and touches nothing from the app graph.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class ImportSectionUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context, PlainCipher())

    private fun bundleFile(json: String): Uri {
        val f = File(context.cacheDir, "import-${System.nanoTime()}.json")
        f.writeText(json)
        return Uri.fromFile(f)
    }

    private val fakeTester = ImportTester { _, _ ->
        listOf(ImportSectionResult("Playback sync", true, "OK (HTTP 200)"))
    }

    @Test
    fun nothingIsWrittenBeforeTheApprovalTap() {
        val store = store()
        val uri = bundleFile(
            """{"appId": "com.connor.movieplayer", "formatVersion": 1, "fields":
                {"syncServerUrl": "https://db.example.com", "syncUsername": "movie-player",
                 "syncPassword": "pw-123", "agentEndpointUrl": "https://agent.example.com/send",
                 "agentToken": "tok-1"}}"""
        )
        rule.setContent {
            ImportSection(store, pendingUri = uri, tester = fakeTester)
        }

        // The summary names sections, never values.
        rule.onNodeWithText(
            "Fills: Playback sync, Ask agent", substring = true
        ).assertExists()

        rule.runOnIdle {
            assertEquals("", store.apiBase)
            assertEquals("", store.syncUsername)
            assertEquals("", store.syncPassword)
            assertEquals("", store.agentToken)
        }

        rule.onNodeWithText("Import").performClick()

        rule.runOnIdle {
            assertEquals("https://db.example.com", store.apiBase)
            assertEquals("movie-player", store.syncUsername)
            assertEquals("pw-123", store.syncPassword)
            assertEquals("https://agent.example.com/send", store.agentUrl)
            assertEquals("tok-1", store.agentToken)
        }
        rule.onNodeWithText("Playback sync: OK (HTTP 200)").assertExists()
    }

    @Test
    fun wrongAppBundleIsRefusedWithoutAnImportButton() {
        val store = store()
        val uri = bundleFile(
            """{"appId": "com.connor.notes", "formatVersion": 1,
                "fields": {"couchUrl": "https://db.example.com"}}"""
        )
        rule.setContent {
            ImportSection(store, pendingUri = uri, tester = fakeTester)
        }

        rule.onNodeWithText(
            "This settings file is for com.connor.notes", substring = true
        ).assertExists()
        assertEquals(
            0,
            rule.onAllNodesWithText("Import").fetchSemanticsNodes().size,
        )
        rule.runOnIdle { assertEquals("", store.apiBase) }
    }

    @Test
    fun unreadableFileShowsTheRawError() {
        val store = store()
        val uri = bundleFile("{broken")
        rule.setContent {
            ImportSection(store, pendingUri = uri, tester = fakeTester)
        }
        rule.onNodeWithText(
            "Not a settings file", substring = true
        ).assertExists()
        rule.runOnIdle { assertEquals("", store.apiBase) }
    }

    @Test
    fun sectionProbesReportRawFailuresVerbatim() {
        val store = store()
        val uri = bundleFile(
            """{"appId": "com.connor.movieplayer", "formatVersion": 1,
                "fields": {"agentEndpointUrl": "https://agent.example.com/send",
                           "agentToken": "tok-1"}}"""
        )
        val failing = ImportTester { _, _ ->
            listOf(
                ImportSectionResult("Ask agent", false, "HTTP 401 Unauthorized: bad token"),
            )
        }
        rule.setContent {
            ImportSection(store, pendingUri = uri, tester = failing)
        }
        rule.onNodeWithText("Import").performClick()
        rule.runOnIdle {
            assertEquals("tok-1", store.agentToken)
        }
        rule.onNodeWithText(
            "Ask agent: HTTP 401 Unauthorized: bad token"
        ).assertExists()
        assertTrue(store.agentUrl.isNotBlank())
    }
}
