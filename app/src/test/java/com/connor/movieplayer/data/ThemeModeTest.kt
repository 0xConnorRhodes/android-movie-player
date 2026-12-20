package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The theme setting: System by default, Light and Dark pin the scheme
 * regardless of the device theme, and the choice persists across store
 * instances (app restarts and updates).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ThemeModeTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context, PlainCipher())

    @Test
    fun defaultsToSystem() {
        assertEquals(ThemeMode.SYSTEM, store().themeMode)
    }

    @Test
    fun systemFollowsDeviceTheme() {
        assertTrue(ThemeMode.SYSTEM.isDark(systemDark = true))
        assertFalse(ThemeMode.SYSTEM.isDark(systemDark = false))
    }

    @Test
    fun lightAndDarkIgnoreDeviceTheme() {
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
        assertFalse(ThemeMode.LIGHT.isDark(systemDark = false))
        assertTrue(ThemeMode.DARK.isDark(systemDark = true))
        assertTrue(ThemeMode.DARK.isDark(systemDark = false))
    }

    @Test
    fun choicePersistsAcrossInstances() {
        store().setThemeMode(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, store().themeMode)
        store().setThemeMode(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, store().themeMode)
        store().setThemeMode(ThemeMode.SYSTEM)
        assertEquals(ThemeMode.SYSTEM, store().themeMode)
    }

    @Test
    fun unknownStoredValueFallsBackToSystem() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putString("theme_mode", "sepia").commit()
        assertEquals(ThemeMode.SYSTEM, store().themeMode)
    }
}
