package com.connor.movieplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** RenameSupport rules: extension splitting, validation, name building. */
class RenameSupportTest {

    @Test
    fun fileWithExtension_splitsBaseAndSuffix() {
        assertEquals("movie", RenameSupport.baseName("movie.mp4", isFile = true))
        assertEquals(".mp4", RenameSupport.extensionOf("movie.mp4", isFile = true))
    }

    @Test
    fun fileWithDotsInMiddle_keepsOnlyLastExtension() {
        assertEquals("Season.1.E02", RenameSupport.baseName("Season.1.E02.mkv", isFile = true))
        assertEquals(".mkv", RenameSupport.extensionOf("Season.1.E02.mkv", isFile = true))
    }

    @Test
    fun fileWithoutExtension_staysWhole() {
        assertEquals("noext", RenameSupport.baseName("noext", isFile = true))
        assertEquals("", RenameSupport.extensionOf("noext", isFile = true))
    }

    @Test
    fun leadingDotIsPartOfName_notExtension() {
        assertEquals(".hidden", RenameSupport.baseName(".hidden", isFile = true))
        assertEquals("", RenameSupport.extensionOf(".hidden", isFile = true))
    }

    @Test
    fun folderNameIsNeverSplit() {
        assertEquals("Show Name", RenameSupport.baseName("Show Name", isFile = false))
        assertEquals("", RenameSupport.extensionOf("Show Name", isFile = false))
        // Even a folder whose name happens to contain a dot.
        assertEquals("S01.E01", RenameSupport.baseName("S01.E01", isFile = false))
        assertEquals("", RenameSupport.extensionOf("S01.E01", isFile = false))
    }

    @Test
    fun buildName_joinsBaseAndExtension() {
        assertEquals("renamed.mp4", RenameSupport.buildName("renamed", ".mp4"))
        assertEquals("renamed", RenameSupport.buildName("  renamed  ", ""))
    }

    @Test
    fun validation_blankNameRejected() {
        assertNotNull(RenameSupport.validationError(""))
        assertNotNull(RenameSupport.validationError("   "))
    }

    @Test
    fun validation_slashRejected() {
        assertNotNull(RenameSupport.validationError("a/b"))
        assertNotNull(RenameSupport.validationError("/"))
    }

    @Test
    fun validation_plainNameAccepted() {
        assertNull(RenameSupport.validationError("e2e-renamed-src"))
        assertNull(RenameSupport.validationError("My Show S01"))
    }
}
