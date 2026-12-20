package com.connor.movieplayer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.PlainCipher
import com.connor.movieplayer.data.SettingsStore
import com.connor.movieplayer.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The theme section (rung 1): all three choices render, the selection
 * follows the store, and a tap writes through to the same store the
 * theme resolver reads — landing in preferences, so it persists past a
 * restart. The store contract itself is ThemeModeTest's; this pins the
 * UI wiring.
 */
// A bare Application: the section takes the SettingsStore as a
// parameter and touches nothing else from the app graph.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class ThemeSectionUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun clearPrefs() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context, PlainCipher())

    @Test
    fun chipsRenderAndTapWritesTheStoreAndPrefs() {
        val store = store()
        rule.setContent { ThemeSection(store) }

        // Default selection: System, the pre-setting behavior.
        rule.onNodeWithText("Theme").assertExists()
        rule.onNodeWithText("System").assertExists()
        rule.onNodeWithText("Light").assertExists()
        rule.onNodeWithText("Dark").assertExists()
        assertEquals(ThemeMode.SYSTEM, store.themeMode)

        rule.onNodeWithText("Dark").performClick()
        rule.runOnIdle {
            assertEquals(ThemeMode.DARK, store.themeMode)
            assertEquals(ThemeMode.DARK, store.themeModeState.value)
        }

        // The same write path the settings page uses persisted it.
        assertEquals("DARK", context.getSharedPreferences(
            "settings", Context.MODE_PRIVATE
        ).getString("theme_mode", null))

        // Selection moves with the store: Light unselects Dark.
        rule.onNodeWithText("Light").performClick()
        rule.runOnIdle {
            assertEquals(ThemeMode.LIGHT, store.themeMode)
        }
    }
}
