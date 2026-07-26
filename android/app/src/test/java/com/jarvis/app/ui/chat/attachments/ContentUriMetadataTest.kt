package com.jarvis.app.ui.chat.attachments

import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * The column lookup [readDisplayName] runs against a plain [MatrixCursor] (no `ContentProvider`
 * needed to resolve one), and [persistReadPermission]'s best-effort real `takePersistableUriPermission`
 * call under Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContentUriMetadataTest {

    // ---------------------------------------------------------------- readDisplayName

    @Test
    fun `a cursor carrying a display name returns it`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
        cursor.addRow(arrayOf("Vacation.jpg"))

        assertEquals("Vacation.jpg", readDisplayName(cursor))
    }

    @Test
    fun `a cursor with no display name column returns null, not a crash`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.SIZE))
        cursor.addRow(arrayOf(2048))

        assertNull(readDisplayName(cursor))
    }

    @Test
    fun `an empty cursor returns null`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))

        assertNull(readDisplayName(cursor))
    }

    // ---------------------------------------------------------------- readFileSize

    @Test
    fun `a cursor carrying a size returns it`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.SIZE))
        cursor.addRow(arrayOf(2048L))

        assertEquals(2048L, readFileSize(cursor))
    }

    @Test
    fun `a cursor with no size column returns null, not a crash`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
        cursor.addRow(arrayOf("Vacation.jpg"))

        assertNull(readFileSize(cursor))
    }

    @Test
    fun `a null size value reads as unknown, never a guessed zero`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.SIZE))
        cursor.addRow(arrayOf<Any?>(null))

        assertNull(readFileSize(cursor))
    }

    // ---------------------------------------------------------------- readLastModified

    @Test
    fun `a cursor carrying a last-modified time returns it`() {
        val cursor = MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED))
        cursor.addRow(arrayOf(1_762_164_900_000L)) // 2025-11-03T10:15:00Z

        assertEquals(Instant.parse("2025-11-03T10:15:00Z"), readLastModified(cursor))
    }

    @Test
    fun `a cursor with no last-modified column returns null, not a crash`() {
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
        cursor.addRow(arrayOf("Vacation.jpg"))

        assertNull(readLastModified(cursor))
    }

    @Test
    fun `a null last-modified value reads as unknown, never epoch zero`() {
        val cursor = MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED))
        cursor.addRow(arrayOf<Any?>(null))

        assertNull(readLastModified(cursor))
    }

    @Test
    fun `a reported zero reads as unknown, per DocumentsContract's own convention`() {
        val cursor = MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED))
        cursor.addRow(arrayOf(0L))

        assertNull(readLastModified(cursor))
    }

    // ---------------------------------------------------------------- persistReadPermission

    @Test
    fun `persisting a read grant never throws, even for a URI nothing granted first`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.picker/1")

        // No exception is the assertion: a provider that rejects the grant is no worse off than
        // before this call existed (see the function's own KDoc) — best-effort, not required.
        persistReadPermission(context.contentResolver, uri)
    }
}
