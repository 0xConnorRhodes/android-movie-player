package com.connor.movieplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Voice record format selection: OGG/Opus is an API 29 pairing; the
 * API 24 device that crashed with "Invalid output format" (and every
 * level below 29) gets MPEG-4/AAC first, with AMR-NB as the
 * unconditional last resort. Sample-rate picking always lands on a
 * rate the encoder advertises, or leaves the platform default.
 */
class RecordFormatTest {

    @Test
    fun `api 29 with an opus encoder keeps ogg first`() {
        val order = RecordFormat.preferenceOrder(29, opusEncoder = true, aacEncoder = true)
        assertEquals(
            listOf(RecordFormat.OGG_OPUS, RecordFormat.MPEG4_AAC, RecordFormat.THREE_GP_AMR),
            order,
        )
    }

    @Test
    fun `api 35 same as 29`() {
        val order = RecordFormat.preferenceOrder(35, opusEncoder = true, aacEncoder = true)
        assertEquals(
            listOf(RecordFormat.OGG_OPUS, RecordFormat.MPEG4_AAC, RecordFormat.THREE_GP_AMR),
            order,
        )
    }

    @Test
    fun `api 28 never offers ogg`() {
        val order = RecordFormat.preferenceOrder(28, opusEncoder = true, aacEncoder = true)
        assertFalse(RecordFormat.OGG_OPUS in order)
        assertEquals(
            listOf(RecordFormat.MPEG4_AAC, RecordFormat.THREE_GP_AMR),
            order,
        )
    }

    @Test
    fun `api 24 without an opus encoder gets aac first`() {
        val order = RecordFormat.preferenceOrder(24, opusEncoder = false, aacEncoder = true)
        assertEquals(
            listOf(RecordFormat.MPEG4_AAC, RecordFormat.THREE_GP_AMR),
            order,
        )
    }

    @Test
    fun `api 29 without an opus encoder falls straight to aac`() {
        val order = RecordFormat.preferenceOrder(29, opusEncoder = false, aacEncoder = true)
        assertEquals(
            listOf(RecordFormat.MPEG4_AAC, RecordFormat.THREE_GP_AMR),
            order,
        )
    }

    @Test
    fun `no aac encoder anywhere still offers amr`() {
        val order = RecordFormat.preferenceOrder(24, opusEncoder = false, aacEncoder = false)
        assertEquals(listOf(RecordFormat.THREE_GP_AMR), order)
        assertEquals(
            listOf(RecordFormat.OGG_OPUS, RecordFormat.MPEG4_AAC, RecordFormat.THREE_GP_AMR),
            RecordFormat.preferenceOrder(35, opusEncoder = true, aacEncoder = true),
        )
    }

    @Test
    fun `extensions and mimes map to the transcription formats`() {
        assertEquals("ogg", RecordFormat.OGG_OPUS.fileExtension)
        assertEquals("m4a", RecordFormat.MPEG4_AAC.fileExtension)
        assertEquals("3gp", RecordFormat.THREE_GP_AMR.fileExtension)
        assertEquals("audio/opus", RecordFormat.OGG_OPUS.encoderMime)
        assertEquals("audio/mp4a-latm", RecordFormat.MPEG4_AAC.encoderMime)
        assertEquals("audio/3gpp", RecordFormat.THREE_GP_AMR.encoderMime)
    }

    @Test
    fun `sample rate prefers 48k then 44100 then the highest advertised`() {
        assertEquals(48_000, pickSampleRate(intArrayOf(8_000, 44_100, 48_000)))
        assertEquals(44_100, pickSampleRate(intArrayOf(8_000, 44_100, 96_000)))
        assertEquals(96_000, pickSampleRate(intArrayOf(8_000, 96_000)))
        assertEquals(8_000, pickSampleRate(intArrayOf(8_000)))
    }

    @Test
    fun `unknown or empty sample rates leave the platform default`() {
        assertNull(pickSampleRate(null))
        assertNull(pickSampleRate(intArrayOf()))
    }
}
