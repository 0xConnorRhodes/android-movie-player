package com.connor.movieplayer.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.data.BrowseItem
import com.connor.movieplayer.data.PositionStore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A finished video's row shows no "Resume at" line; a partially watched one
 * keeps it. The row re-reads the store when a write lands, so a video that
 * ends (or is restarted) while its folder is on screen updates in place.
 * (The dimming itself is pixels — covered by the played-gray e2e scenario.)
 */
// A bare Application: FileRow needs only a PositionStore, no app graph.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class FileRowTest {

    @get:Rule
    val rule = createComposeRule()

    private val store = PositionStore(ApplicationProvider.getApplicationContext())
    private val item = BrowseItem.Media(
        name = "01-show.mp4",
        uri = "content://docs/tree/root/document/root%2Fshow%2F01-show.mp4",
        isVideo = true,
        size = 1L,
        lastModified = 0L,
    )

    private fun setContent() {
        rule.setContent {
            MaterialTheme {
                FileRow(item = item, positions = store, onClick = {}, onRename = {}, onDelete = {})
            }
        }
        rule.waitForIdle()
    }

    private fun hint() = rule.onNodeWithText("Resume at 10:00", substring = true)

    @Test
    fun finishedVideo_showsNoResumeHint() {
        store.markFinished(item.uri)
        setContent()
        rule.onNodeWithText("01-show.mp4").assertIsDisplayed()
        hint().assertDoesNotExist()
    }

    @Test
    fun partiallyWatchedVideo_keepsItsResumeHint() {
        store.set(item.uri, 600_000L)
        setContent()
        hint().assertIsDisplayed()
    }

    @Test
    fun rowFollowsTheStore() {
        store.markFinished(item.uri)
        setContent()
        hint().assertDoesNotExist()

        // Rewatched and stopped partway -> normal row with its hint.
        store.set(item.uri, 600_000L)
        rule.waitForIdle()
        hint().assertIsDisplayed()

        // Played to the end while the list is up -> hint gone again.
        store.markFinished(item.uri)
        rule.waitForIdle()
        hint().assertDoesNotExist()
    }
}
