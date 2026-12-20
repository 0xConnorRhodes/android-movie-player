package com.connor.movieplayer.ui

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.connor.movieplayer.downloads.LibraryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Folder rows: the star indicator only shows on starred rows, sits
 * right-justified to the LEFT of the row's trailing download button, and
 * the long-press menu names the current state ("Star folder" / "Unstar
 * folder") without losing the existing actions.
 */
// A bare Application: UnifiedDirRow needs no app graph.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class UnifiedDirRowTest {

    @get:Rule
    val rule = createComposeRule()

    private var toggled = 0

    private val dir = LibraryEntry.Dir(
        name = "My Course",
        downloadedCount = 0,
        totalCount = 4,
        totalSize = 4_000_000L,
        isEmpty = false,
    )

    private fun setContent(starred: Boolean) {
        rule.setContent {
            MaterialTheme {
                UnifiedDirRow(
                    entry = dir,
                    starred = starred,
                    onToggleStar = { toggled++ },
                    onClick = {},
                    onDownloadAll = {},
                    onRename = {},
                    onDelete = {},
                )
            }
        }
        rule.waitForIdle()
    }

    private fun openMenu() {
        rule.onNodeWithText("My Course").performTouchInput { longClick() }
        rule.waitForIdle()
    }

    @Test
    fun unstarredRow_hasNoStarIndicator_andOffersStarFolder() {
        setContent(starred = false)
        rule.onNodeWithContentDescription("Starred").assertDoesNotExist()

        openMenu()
        rule.onNodeWithText("Star folder").assertIsDisplayed()
    }

    @Test
    fun starredRow_showsTheIndicator_andOffersUnstarFolder() {
        setContent(starred = true)
        rule.onNodeWithContentDescription("Starred").assertIsDisplayed()

        openMenu()
        rule.onNodeWithText("Unstar folder").assertIsDisplayed()
    }

    @Test
    fun menuStarItem_toggles() {
        setContent(starred = false)
        openMenu()
        rule.onNodeWithText("Star folder").performClick()
        rule.waitForIdle()
        assertEquals(1, toggled)
    }

    @Test
    fun existingMenuActions_survive() {
        setContent(starred = false)
        openMenu()
        // The download-all action is still on offer next to the star item.
        rule.onNodeWithText("Download all").assertIsDisplayed()
        rule.onNodeWithText("Delete folder everywhere").assertIsDisplayed()
    }

    @Test
    fun star_sitsLeftOfTheDownloadButton() {
        setContent(starred = true)
        // The unmerged tree: the row's clickable merges descendants, so the
        // merged tree surfaces the star's description on the whole row.
        val star = rule.onNodeWithContentDescription("Starred", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val download = rule.onNodeWithContentDescription(
            "Download all in My Course", useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "star ($star) should end left of the download button ($download)",
            star.right <= download.left,
        )
    }

    @Test
    fun unstarredRow_keepsTheDownloadButton_withoutStar() {
        setContent(starred = false)
        rule.onNodeWithContentDescription("Download all in My Course").assertIsDisplayed()
        rule.onNodeWithContentDescription("Starred").assertDoesNotExist()
        assertFalse(toggled != 0)
    }
}
