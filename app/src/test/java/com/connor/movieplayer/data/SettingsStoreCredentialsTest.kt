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

    // --- Ask agent config: same contract as the sync setup above ---

    @Test
    fun agentTokenPersistsAcrossInstancesAndIsEncryptedAtRest() {
        val s = store()
        assertEquals("", s.agentToken)
        s.setAgentUrl("https://agent.example.com/notes/send")
        s.setAgentToken("agent-token-value-123")

        // A fresh store over the same preferences (app restart) sees
        // the token without re-entry. This is the send path's read:
        // PlayerScreen passes settings.agentUrl / settings.agentToken
        // to sendToAgent at tap time.
        val reopened = store()
        assertEquals("https://agent.example.com/notes/send", reopened.agentUrl)
        assertEquals("agent-token-value-123", reopened.agentToken)

        val raw = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getString("winter_token_enc", null)
        assertFalse(raw.isNullOrEmpty())
        assertFalse(raw!!.contains("agent-token-value-123"))
    }

    @Test
    fun clearingAgentTokenStoresEmpty() {
        val s = store()
        s.setAgentToken("agent-token-value-123")
        s.setAgentToken("")
        assertEquals("", store().agentToken)
    }
}
