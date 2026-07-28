package com.jarvis.app.ui.chat.attachments

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [runFileDownload]'s orchestration — in particular, that a completing download settles into
 * [FileDownloadState.Downloaded] **and stops there**. [runFileDownload] takes no parameter that
 * could open the resulting file at all (see its own doc), so there is nothing here to spy on to
 * prove "it didn't open" — these tests instead pin the one thing that guarantee rests on: the
 * function returns having only ever driven [FileChipDownload]'s own state, never anything else.
 * [chipBodyTapAction]'s own test (`FileChipDownloadTest`) pins the other half — that opening is
 * `Downloaded`'s tap action, reachable only by a later, separate tap.
 */
class FileChipDownloadRunnerTest {

    private fun destinationFile() = File("/tmp/attachment_files/att_1")

    @Test
    fun `an already-cached destination settles into Downloaded without calling download`() = runTest {
        val fileState = FileChipDownload(cachedAtStart = false)
        fileState.start()
        var downloadCalled = false

        runFileDownload(
            fileState = fileState,
            resolveDestination = { destinationFile() to true },
            download = { _, _ -> downloadCalled = true; true },
            onStateChanged = {},
        )

        assertEquals(FileDownloadState.Downloaded, fileState.current)
        assertTrue("an already-cached hit must not re-fetch", !downloadCalled)
    }

    @Test
    fun `a successful fetch settles into Downloaded and reports the state change`() = runTest {
        val fileState = FileChipDownload(cachedAtStart = false)
        fileState.start()
        var stateChangeCount = 0

        runFileDownload(
            fileState = fileState,
            resolveDestination = { destinationFile() to false },
            download = { _, _ -> true },
            onStateChanged = { stateChangeCount++ },
        )

        assertEquals(FileDownloadState.Downloaded, fileState.current)
        assertTrue("expected at least one onStateChanged call", stateChangeCount > 0)
    }

    @Test
    fun `a failed fetch reverts to Undownloaded — the download button is its own retry`() = runTest {
        val fileState = FileChipDownload(cachedAtStart = false)
        fileState.start()

        runFileDownload(
            fileState = fileState,
            resolveDestination = { destinationFile() to false },
            download = { _, _ -> false },
            onStateChanged = {},
        )

        assertEquals(FileDownloadState.Undownloaded, fileState.current)
    }

    @Test
    fun `progress from download drives Downloading's fraction`() = runTest {
        val fileState = FileChipDownload(cachedAtStart = false)
        fileState.start()
        val observedFractions = mutableListOf<FileDownloadState>()

        runFileDownload(
            fileState = fileState,
            resolveDestination = { destinationFile() to false },
            download = { _, onProgress ->
                onProgress(0.5f)
                observedFractions.add(fileState.current)
                true
            },
            onStateChanged = {},
        )

        assertEquals(listOf(FileDownloadState.Downloading(0.5f)), observedFractions)
        assertEquals(FileDownloadState.Downloaded, fileState.current)
    }

    @Test
    fun `a cancelled fetch reverts to Undownloaded and rethrows`() = runTest {
        val fileState = FileChipDownload(cachedAtStart = false)
        fileState.start()

        var threw = false
        try {
            runFileDownload(
                fileState = fileState,
                resolveDestination = { destinationFile() to false },
                download = { _, _ -> throw CancellationException("cancelled") },
                onStateChanged = {},
            )
        } catch (_: CancellationException) {
            threw = true
        }

        assertTrue("CancellationException must propagate, never be swallowed", threw)
        assertEquals(FileDownloadState.Undownloaded, fileState.current)
    }
}
