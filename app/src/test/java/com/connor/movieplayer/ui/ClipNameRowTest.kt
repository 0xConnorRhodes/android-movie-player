package com.connor.movieplayer.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsDisplayed
import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The clip name field starts EMPTY — the auto-generated default title must
 * never sit in the text box (regression guard: it used to be pre-filled).
 * Save resolves what's typed, falling back to the default only when the
 * field is left blank, and the default is never written back into the field.
 */
// A bare Application: ClipNameRow is pure Compose — no app graph needed.
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [35])
class ClipNameRowTest {

    @get:Rule
    val rule = createComposeRule()

    private val saved = mutableListOf<String>()

    private fun setContent(defaultName: String = "e2e-testsrc_00-00-00_00-00-15") {
        rule.setContent {
            ClipNameRow(
                defaultName = defaultName,
                exporting = false,
                onSave = { saved.add(it) },
            )
        }
        rule.waitForIdle()
    }

    private fun nameField() = rule.onNode(hasSetTextAction())

    @Test
    fun fieldStartsEmpty_withPlaceholderHint_notTheGeneratedTitle() {
        setContent()
        nameField().assertTextContains("")
        // The generated title appears nowhere in the tree as text. (Whether
        // the "My clip" placeholder renders is asserted in the e2e trim
        // scenario — M3 placeholder semantics are unreliable under
        // Robolectric's animation clock.)
        rule.onNodeWithText("e2e-testsrc_00-00-00_00-00-15").assertDoesNotExist()    }

    @Test
    fun typedTitleIsUsedVerbatim_onSave() {
        setContent()
        nameField().performTextInput("Sample Movie")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Sample Movie"), saved)
    }

    @Test
    fun blankField_savesDefaultName_andFieldStaysEmpty() {
        setContent()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(listOf("e2e-testsrc_00-00-00_00-00-15"), saved)
        // Save must not push the default back into the box.
        nameField().assertTextContains("")
    }

    @Test
    fun whitespaceOnlyField_savesDefaultName() {
        setContent()
        nameField().performTextInput("   ")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals(listOf("e2e-testsrc_00-00-00_00-00-15"), saved)
    }
}
