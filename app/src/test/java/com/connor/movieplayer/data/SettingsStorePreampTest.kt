package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The default preamp gain survives a settings save and load, and the +5 dB
 * boost ceiling holds on both paths: values between the old +2 mark and the
 * ceiling round-trip exactly, values above the ceiling clamp to +5 dB (on
 * save, and on read of a value stored under the old +15 ceiling).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SettingsStorePreampTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context, PlainCipher())

    @Test
    fun `gain above the old +2 mark survives save and load`() {
        store().setDefaultGainDb(3.5f)
        assertEquals(3.5f, store().defaultGainDb, 0f)
    }

    @Test
    fun `gain above the +5 ceiling clamps on save`() {
        store().setDefaultGainDb(12f)
        assertEquals(5f, store().defaultGainDb, 0f)
        assertEquals(5f, store().defaultGainDbState.value, 0f)
    }

    @Test
    fun `stored gain from the old +15 ceiling clamps on read`() {
        // A value written by the previous release, read by this one.
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().putFloat("defaultGainDb", 15f).commit()
        assertEquals(5f, store().defaultGainDb, 0f)
    }
}
