package com.connor.movieplayer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The once-only sync setup: URL + username + password entered once in
 * Settings persist across store instances (i.e. across app updates),
 * the password is never stored in plain text, and sync stays
 * unconfigured until all three are present.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SettingsStoreCredentialsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun store() = SettingsStore(context, PlainCipher())

    @Test
    fun unconfiguredByDefault() {
        val s = store()
        assertEquals("", s.apiBase)
        assertEquals("", s.syncUsername)
        assertEquals("", s.syncPassword)
        assertNull(s.syncCredentials())
    }

    @Test
    fun credentialsRequireAllThreeParts() {
        val s = store()
        s.setApiBase("https://db.example.com")
        s.setSyncUsername("movie-player")
        assertNull(s.syncCredentials())
        s.setSyncPassword("pw-123")
        assertEquals(
            SyncCredentials("movie-player", "pw-123"),
            s.syncCredentials(),
        )
    }

    @Test
    fun setupPersistsAcrossInstancesAndPasswordIsEncryptedAtRest() {
        val s = store()
        s.setApiBase("https://db.example.com")
        s.setSyncUsername("movie-player")
        s.setSyncPassword("pw-123-secret")

        // A fresh store over the same preferences (an app update /
        // restart) sees the completed setup without re-entry.
        val reopened = store()
        assertEquals(
            SyncCredentials("movie-player", "pw-123-secret"),
            reopened.syncCredentials(),
        )

        val raw = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getString("sync_password_enc", null)
        assertFalse(raw.isNullOrEmpty())
        assertFalse(raw!!.contains("pw-123-secret"))
    }

    @Test
    fun clearingPasswordUnconfiguresSync() {
        val s = store()
        s.setApiBase("https://db.example.com")
        s.setSyncUsername("movie-player")
        s.setSyncPassword("pw-123")
        s.setSyncPassword("")
        assertNull(store().syncCredentials())
    }
}
