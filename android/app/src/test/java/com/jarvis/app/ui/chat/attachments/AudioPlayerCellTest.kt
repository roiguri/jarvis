package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

/** [formatAudioDuration]'s `m:ss` rendering — the voice player's elapsed/total label. */
class AudioPlayerCellTest {

    @Test
    fun `zero renders as 0 colon 00`() {
        assertEquals("0:00", formatAudioDuration(0))
    }

    @Test
    fun `seconds under a minute pad to two digits`() {
        assertEquals("0:07", formatAudioDuration(7_000))
        assertEquals("0:45", formatAudioDuration(45_000))
    }

    @Test
    fun `a whole number of minutes shows zero seconds`() {
        assertEquals("2:00", formatAudioDuration(120_000))
    }

    @Test
    fun `minutes and seconds combine, seconds still zero-padded`() {
        assertEquals("4:05", formatAudioDuration(245_000))
    }

    @Test
    fun `a sub-second remainder truncates rather than rounds up a second`() {
        assertEquals("0:59", formatAudioDuration(59_999))
    }

    @Test
    fun `a negative value floors to zero rather than a malformed label`() {
        assertEquals("0:00", formatAudioDuration(-500))
    }
}
