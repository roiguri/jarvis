package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionLayout
import com.jarvis.app.data.apps.CollectionSchemaDto
import com.jarvis.app.data.apps.ResolvedFileDto
import com.jarvis.app.data.apps.SchemaFieldDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CollectionsFilesTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun decodeFileFieldHandlesAvailableAndUnavailable() {
        val imageEl = json.parseToJsonElement(
            """{"id":"file:abc123","kind":"image","mime_type":"image/jpeg","filename":"chair.jpg","size":12345,"state":"available"}""",
        )
        val decoded = decodeFieldValue("file", imageEl) as FieldValue.File
        assertEquals("file:abc123", decoded.id)
        assertEquals("image", decoded.kind)
        assertEquals("image/jpeg", decoded.mimeType)
        assertEquals("chair.jpg", decoded.filename)
        assertEquals(12345L, decoded.size)
        assertTrue(decoded.isAvailable)
        assertTrue(decoded.isImage)
        assertTrue(decoded.isVisualMedia)

        val expiredEl = json.parseToJsonElement(
            """{"id":"file:old1","kind":"image","mime_type":"image/jpeg","filename":"old.jpg","size":100,"state":"expired"}""",
        )
        val expired = decodeFieldValue("file", expiredEl) as FieldValue.File
        assertFalse(expired.isAvailable)
        assertFalse(expired.isVisualMedia)

        // Malformed or bare string without object shape drops cleanly.
        assertNull(decodeFieldValue("file", JsonPrimitive("file:raw")))
        assertNull(decodeFieldValue("file", json.parseToJsonElement("""{"kind":"image"}""")))
    }

    @Test
    fun rowExtrasSeparatesVisualMediaFromDocsAndUnavailable() {
        val schema = CollectionSchemaDto(
            fields = listOf(
                SchemaFieldDto("image", "file"),
                SchemaFieldDto("receipt", "file"),
                SchemaFieldDto("old_photo", "file"),
                SchemaFieldDto("voice_note", "file"),
            ),
        )
        assertTrue(schemaHasFileFields(schema))
        assertFalse(schemaHasFileFields(CollectionSchemaDto(fields = listOf(SchemaFieldDto("url", "url")))))

        val item = CollectionItemDto(
            itemId = 1,
            title = "Armchair",
            fields = mapOf(
                "image" to json.parseToJsonElement(
                    """{"id":"file:img1","kind":"image","mime_type":"image/jpeg","filename":"a.jpg","size":500,"state":"available"}""",
                ),
                "receipt" to json.parseToJsonElement(
                    """{"id":"file:pdf1","kind":"document","mime_type":"application/pdf","filename":"q.pdf","size":900,"state":"available"}""",
                ),
                "old_photo" to json.parseToJsonElement(
                    """{"id":"file:old1","kind":"image","mime_type":"image/jpeg","filename":"x.jpg","size":100,"state":"deleted"}""",
                ),
                "voice_note" to json.parseToJsonElement(
                    """{"id":"file:aud1","kind":"audio","mime_type":"audio/ogg","filename":"n.ogg","size":400,"state":"available"}""",
                ),
            ),
        )

        val extras = rowExtras(schema, item, LocalDate.of(2026, 10, 4), emptySet())
        assertEquals(1, extras.media.size)
        assertEquals("Image", extras.media[0].fieldName)
        assertEquals("file:img1", extras.media[0].file.id)

        val fileChips = extras.chips.filterIsInstance<RowChip.File>()
        assertEquals(listOf("Receipt", "Old photo", "Voice note"), fileChips.map { it.label })
        assertFalse(fileChips[1].file.isAvailable)
        assertTrue(fileChips[2].file.isAudio)
    }

    @Test
    fun itemSheetCarriesFileFieldsInSchemaOrder() {
        val header = CollectionHeaderDto(
            name = "Shopping",
            schema = CollectionSchemaDto(
                fields = listOf(SchemaFieldDto("image", "file"), SchemaFieldDto("receipt", "file")),
            ),
        )
        val item = CollectionItemDto(
            itemId = 7,
            title = "Lamp",
            fields = mapOf(
                "image" to json.parseToJsonElement(
                    """{"id":"file:i1","kind":"image","mime_type":"image/jpeg","filename":"lamp.jpg","size":200,"state":"expired"}""",
                ),
                "receipt" to json.parseToJsonElement(
                    """{"id":"file:r1","kind":"document","mime_type":"application/pdf","filename":"lamp.pdf","size":800,"state":"available"}""",
                ),
            ),
        )
        val sheet = itemSheet(header, item)
        assertEquals(2, sheet.fields.size)
        assertEquals("Image", sheet.fields[0].label)
        assertFalse((sheet.fields[0].value as SheetValue.File).file.isAvailable)
        assertEquals("Receipt", sheet.fields[1].label)
        assertTrue((sheet.fields[1].value as SheetValue.File).file.isAvailable)
    }

    @Test
    fun resolvedFileDtoConvertsToAttachmentAndLayoutRoundTrips() {
        val dto = ResolvedFileDto(
            attachmentId = "att_01abc",
            kind = "image",
            mimeType = "image/jpeg",
            filename = "chair.jpg",
            size = 4812,
            width = 240,
            height = 160,
            blurPreview = "abc",
        )
        val att = dto.toAttachment()
        assertEquals("att_01abc", att.id)
        assertEquals("image", att.kind)
        assertEquals(240, att.width)
        assertEquals(160, att.height)
        assertEquals("abc", att.blurPreview)

        assertEquals(CollectionLayout.LIST, CollectionLayout.fromWire(null))
        assertEquals(CollectionLayout.LIST, CollectionLayout.fromWire("unknown"))
        assertEquals(CollectionLayout.CARDS, CollectionLayout.fromWire("cards"))
    }
}
