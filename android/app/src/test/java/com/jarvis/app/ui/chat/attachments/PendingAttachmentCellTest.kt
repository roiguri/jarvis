package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [shouldShowPendingUploadRing]'s own pure state-machine test — the plain, Compose-free logic
 * that keeps a hard-failed message's ring from contradicting its own "Not delivered" footer
 * (§7b), pulled out the same way [FileChipDownloadState]'s own transitions are, so it can be
 * pinned without standing up Compose.
 */
class PendingAttachmentCellTest {

    @Test
    fun `an unconfirmed part on a still-queued message shows the ring`() {
        assertTrue(shouldShowPendingUploadRing(uploadedId = null, messageFailed = false))
    }

    @Test
    fun `a confirmed part never shows the ring, queued or not`() {
        assertFalse(shouldShowPendingUploadRing(uploadedId = "att_a", messageFailed = false))
        assertFalse(shouldShowPendingUploadRing(uploadedId = "att_a", messageFailed = true))
    }

    @Test
    fun `an unconfirmed part on a hard-failed message stops claiming to be in flight`() {
        assertFalse(shouldShowPendingUploadRing(uploadedId = null, messageFailed = true))
    }
}
