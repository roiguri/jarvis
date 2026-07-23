package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [FileChipDownload]'s transitions, pure and Compose-free — the same reasoning
 * `SlashMenuStateTest` already applies to its own state machine.
 */
class FileChipDownloadTest {

    @Test
    fun `starts undownloaded when nothing is cached`() {
        val download = FileChipDownload(cachedAtStart = false)

        assertEquals(FileDownloadState.Undownloaded, download.current)
    }

    @Test
    fun `starts downloaded when the file is already cached`() {
        val download = FileChipDownload(cachedAtStart = true)

        assertEquals(FileDownloadState.Downloaded, download.current)
    }

    @Test
    fun `start moves undownloaded to downloading with no fraction yet`() {
        val download = FileChipDownload(cachedAtStart = false)

        download.start()

        assertEquals(FileDownloadState.Downloading(null), download.current)
    }

    @Test
    fun `progress updates the fraction while downloading`() {
        val download = FileChipDownload(cachedAtStart = false)
        download.start()

        download.progress(0.42f)

        assertEquals(FileDownloadState.Downloading(0.42f), download.current)
    }

    @Test
    fun `succeeded moves downloading to downloaded`() {
        val download = FileChipDownload(cachedAtStart = false)
        download.start()

        download.succeeded()

        assertEquals(FileDownloadState.Downloaded, download.current)
    }

    @Test
    fun `cancelling a download reverts to undownloaded`() {
        val download = FileChipDownload(cachedAtStart = false)
        download.start()
        download.progress(0.3f)

        download.revertToUndownloaded()

        assertEquals(FileDownloadState.Undownloaded, download.current)
    }

    @Test
    fun `a failed download reverts to undownloaded — the download button IS the retry`() {
        val download = FileChipDownload(cachedAtStart = false)
        download.start()

        download.revertToUndownloaded()

        assertEquals(FileDownloadState.Undownloaded, download.current)
    }

    @Test
    fun `markCached promotes an undownloaded chip once the async cache check resolves`() {
        val download = FileChipDownload(cachedAtStart = false)

        download.markCached()

        assertEquals(FileDownloadState.Downloaded, download.current)
    }

    @Test
    fun `markCached never clobbers a download the user already started`() {
        val download = FileChipDownload(cachedAtStart = false)
        download.start()
        download.progress(0.5f)

        download.markCached()

        assertEquals(FileDownloadState.Downloading(0.5f), download.current)
    }

    @Test
    fun `start is a no-op once already downloaded`() {
        val download = FileChipDownload(cachedAtStart = true)

        download.start()

        assertEquals(FileDownloadState.Downloaded, download.current)
    }

    // ---------------------------------------------------------------- chipBodyTapAction

    @Test
    fun `an undownloaded chip's body tap starts the download`() {
        assertEquals(ChipBodyTapAction.START_DOWNLOAD, chipBodyTapAction(FileDownloadState.Undownloaded))
    }

    @Test
    fun `a downloaded chip's body tap opens the file — always a separate tap from the one that downloaded it`() {
        assertEquals(ChipBodyTapAction.OPEN, chipBodyTapAction(FileDownloadState.Downloaded))
    }

    @Test
    fun `a downloading chip's body tap does nothing — only the ring itself cancels`() {
        assertEquals(ChipBodyTapAction.NONE, chipBodyTapAction(FileDownloadState.Downloading(0.4f)))
        assertEquals(ChipBodyTapAction.NONE, chipBodyTapAction(FileDownloadState.Downloading(null)))
    }
}
