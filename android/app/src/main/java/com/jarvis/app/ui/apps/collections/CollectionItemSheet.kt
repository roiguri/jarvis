package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.chat.attachments.formatAttachmentSize
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.ActionToastState
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.theme.JarvisColors
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(16.dp)
private val LABEL_WIDTH = 92.dp

/** Each side reads by its own first strong character: Hebrew and Latin text share one sheet. */
private val CONTENT_DIRECTION = TextStyle(textDirection = TextDirection.Content)

/**
 * One item, read in full: the collection and section it sits in, when it was added and
 * changed, its status, every field it has, and its notes.
 *
 * **Only the status is editable here**, as one button per state, and the line under the sheet
 * says where everything else is edited. An archived collection's sheet edits nothing: its
 * status is a chip and the line says so.
 *
 * The drawer's own heading carries the title and the kicker, and the rest scrolls beneath it,
 * so a long note never pushes the title out of sight.
 */
@Composable
fun CollectionItemSheet(
    sheet: ItemSheet,
    toast: ActionToastState,
    confirmingDelete: Boolean,
    busy: Boolean,
    deleting: Boolean,
    onSetStatus: (String) -> Unit,
    onAskDelete: () -> Unit,
    onKeep: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
    resolvedFiles: Map<String, FileResolution> = emptyMap(),
    baseUrl: String? = null,
    imageLoader: ImageLoader? = null,
    downloader: AttachmentFileDownloader? = null,
    audioPlayback: AudioPlaybackController? = null,
    onRequestFile: (String, Boolean) -> Unit = { _, _ -> },
    onOpenMedia: (String) -> Unit = {},
) {
    BottomDrawer(title = sheet.title, subtitle = sheet.kicker, onDismiss = onDismiss) {
        // The drawer is a window of its own, above the page, so a toast on the page would sit
        // under its scrim. This one is drawn inside it and is the only one shown while it is open.
        Box(modifier = Modifier.weight(1f, fill = false)) {
            SheetContent(
                sheet = sheet,
                confirmingDelete = confirmingDelete,
                busy = busy,
                deleting = deleting,
                onSetStatus = onSetStatus,
                onAskDelete = onAskDelete,
                onKeep = onKeep,
                onConfirmDelete = onConfirmDelete,
                resolvedFiles = resolvedFiles,
                baseUrl = baseUrl,
                imageLoader = imageLoader,
                downloader = downloader,
                audioPlayback = audioPlayback,
                onRequestFile = onRequestFile,
                onOpenMedia = onOpenMedia,
            )
            ActionToastHost(toast, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        }
    }
}

@Composable
private fun SheetContent(
    sheet: ItemSheet,
    confirmingDelete: Boolean,
    busy: Boolean,
    deleting: Boolean,
    onSetStatus: (String) -> Unit,
    onAskDelete: () -> Unit,
    onKeep: () -> Unit,
    onConfirmDelete: () -> Unit,
    resolvedFiles: Map<String, FileResolution>,
    baseUrl: String?,
    imageLoader: ImageLoader?,
    downloader: AttachmentFileDownloader?,
    audioPlayback: AudioPlaybackController?,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (String) -> Unit,
) {
    val colors = LocalJarvisColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp),
    ) {
        if (sheet.meta.isNotEmpty()) {
            Text(text = sheet.meta, fontSize = 12.5.sp, color = colors.textSecondary)
        }
        sheet.status?.let { status ->
            Column {
                SheetLabel("Status")
                StateChip(status, colors)
            }
        }
        sheet.editor?.let { editor ->
            Column {
                SheetLabel("Status")
                StatusButtons(editor, enabled = !deleting, onSetStatus = onSetStatus)
                editor.hint?.let { hint ->
                    Text(
                        text = hint,
                        fontSize = 12.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(start = 2.dp, top = 8.dp),
                    )
                }
            }
        }
        if (sheet.fields.isNotEmpty()) {
            FieldsCard(
                fields = sheet.fields,
                colors = colors,
                resolvedFiles = resolvedFiles,
                baseUrl = baseUrl,
                imageLoader = imageLoader,
                downloader = downloader,
                audioPlayback = audioPlayback,
                onRequestFile = onRequestFile,
                onOpenMedia = onOpenMedia,
            )
        }
        sheet.notes?.let { notes ->
            Column {
                SheetLabel("Notes")
                Text(
                    text = notes,
                    style = CONTENT_DIRECTION,
                    fontSize = 14.5.sp,
                    lineHeight = 22.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CARD_SHAPE)
                        .background(MaterialTheme.colorScheme.background)
                        .border(1.dp, colors.borderCard, CARD_SHAPE)
                        .padding(horizontal = 15.dp, vertical = 12.dp),
                )
            }
        }
        Text(text = sheetEditHint(sheet), fontSize = 12.sp, lineHeight = 17.sp, color = colors.textTertiary)
        sheet.deleteQuestion?.let { question ->
            HorizontalDivider(color = colors.borderDivider)
            if (confirmingDelete) {
                DeleteConfirm(question, deleting, busy, onKeep, onConfirmDelete)
            } else {
                SheetButton(
                    label = "Delete item",
                    tone = ButtonTone.DestructiveOutline,
                    enabled = !busy,
                    onClick = onAskDelete,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (sheet.archived) {
            HorizontalDivider(color = colors.borderDivider)
            Text(
                text = SHEET_ARCHIVED_NOTE,
                fontSize = 13.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * One button per state, the current one filled and carrying a check. Each is 48 dp tall, so the
 * drawn shape is itself the target and the press is drawn on it with nothing to move. Tapping
 * the current state does nothing: it is already what the item is.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusButtons(editor: StatusEditor, enabled: Boolean, onSetStatus: (String) -> Unit) {
    val colors = LocalJarvisColors.current
    val accent = MaterialTheme.colorScheme.primary
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        editor.states.forEach { option ->
            val shape = RoundedCornerShape(percent = 50)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    // Dimmed, like the delete buttons, while a delete of this item is in flight:
                    // a status tap would be ignored, and a control that quietly does nothing reads
                    // as broken.
                    .alpha(if (enabled) 1f else DISABLED_BUTTON_ALPHA)
                    .clip(shape)
                    .background(if (option.current) accent else MaterialTheme.colorScheme.background)
                    .border(1.dp, if (option.current) accent else colors.borderField, shape)
                    // Selectable, so the current state reads as selected rather than disabled; its
                    // tap does nothing, since it is already what the item is.
                    .selectable(
                        selected = option.current,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = { if (!option.current) onSetStatus(option.name) },
                    )
                    .padding(horizontal = 16.dp),
            ) {
                if (option.current) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        // Decorative: the button's own label says which state it is.
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = option.label,
                    style = CONTENT_DIRECTION,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (option.current) MaterialTheme.colorScheme.onPrimary else colors.iconPrimary,
                )
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(
        text = text.uppercase(),
        fontSize = 11.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.8.sp,
        color = LocalJarvisColors.current.textTertiary,
        modifier = Modifier.padding(start = 2.dp, bottom = 7.dp),
    )
}

/** The fields as a table: a label on the left, its value on the right (file fields stack inline). */
@Composable
private fun FieldsCard(
    fields: List<SheetField>,
    colors: JarvisColors,
    resolvedFiles: Map<String, FileResolution>,
    baseUrl: String?,
    imageLoader: ImageLoader?,
    downloader: AttachmentFileDownloader?,
    audioPlayback: AudioPlaybackController?,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, colors.borderCard, CARD_SHAPE)
            .padding(horizontal = 15.dp),
    ) {
        fields.forEachIndexed { index, field ->
            if (index > 0) HorizontalDivider(color = colors.borderDivider)
            val fileValue = field.value as? SheetValue.File
            if (fileValue != null && fileValue.file.isAvailable) {
                FileFieldRow(
                    label = field.label,
                    file = fileValue.file,
                    colors = colors,
                    resolution = resolvedFiles[fileValue.file.id],
                    baseUrl = baseUrl,
                    imageLoader = imageLoader,
                    downloader = downloader,
                    audioPlayback = audioPlayback,
                    onRequestFile = onRequestFile,
                    onOpenMedia = onOpenMedia,
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 11.dp),
                ) {
                    Text(
                        text = field.label,
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .width(LABEL_WIDTH)
                            .padding(top = 1.dp),
                    )
                    ValueCell(field.value, colors, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FileFieldRow(
    label: String,
    file: FieldValue.File,
    colors: JarvisColors,
    resolution: FileResolution?,
    baseUrl: String?,
    imageLoader: ImageLoader?,
    downloader: AttachmentFileDownloader?,
    audioPlayback: AudioPlaybackController?,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (String) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                color = colors.textSecondary,
            )
            val meta = buildString {
                file.filename?.let { append(it) }
                if (file.size > 0L) {
                    if (isNotEmpty()) append(" · ")
                    append(formatAttachmentSize(file.size.toInt()))
                }
            }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    fontSize = 11.5.sp,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        when {
            file.isVisualMedia && imageLoader != null -> {
                CollectionVisualTile(
                    file = file,
                    resolution = resolution,
                    baseUrl = baseUrl,
                    imageLoader = imageLoader,
                    onRequestFile = onRequestFile,
                    onClick = { onOpenMedia(file.id) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                )
            }
            downloader != null && audioPlayback != null -> {
                CollectionSheetFileWidget(
                    file = file,
                    resolution = resolution,
                    baseUrl = baseUrl,
                    downloader = downloader,
                    audioPlayback = audioPlayback,
                    onRequestFile = onRequestFile,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueCell(value: SheetValue, colors: JarvisColors, modifier: Modifier) {
    when (value) {
        is SheetValue.Plain -> Text(
            text = value.text,
            style = CONTENT_DIRECTION,
            fontSize = 14.5.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Right,
            modifier = modifier,
        )
        is SheetValue.Money -> Text(
            text = value.text,
            fontSize = 15.5.sp,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Right,
            modifier = modifier,
        )
        is SheetValue.Rating -> Text(
            text = value.text,
            fontSize = 16.sp,
            letterSpacing = 1.5.sp,
            color = colors.warning,
            textAlign = TextAlign.Right,
            modifier = modifier,
        )
        is SheetValue.Choice -> Row(modifier = modifier, horizontalArrangement = Arrangement.End) {
            ChoiceChip(value.text, colors)
        }
        is SheetValue.Link -> Row(modifier = modifier, horizontalArrangement = Arrangement.End) {
            LinkChip(RowChip.Link(value.domain, value.url), colors)
        }
        is SheetValue.Tags -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            modifier = modifier,
        ) {
            value.tags.forEach { TagPill(it, active = false, colors = colors) }
        }
        is SheetValue.File -> {
            val f = value.file
            val stateLabel = if (f.state == "expired") "File expired" else "File removed"
            val text = if (!f.filename.isNullOrBlank()) "${f.filename} · $stateLabel" else stateLabel
            Row(modifier = modifier, horizontalArrangement = Arrangement.End) {
                Text(
                    text = text,
                    fontSize = 12.sp,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.chipBackground)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

/**
 * The delete question in place of the button, with Keep and Delete beneath it. In the sheet's own
 * footer rather than a dialog: a second modal over a modal sheet is heavier than the question
 * deserves, and the item it is about stays in view above it. Both buttons are disabled while the
 * delete is in flight, and Delete also while another write on the item is.
 */
@Composable
private fun DeleteConfirm(
    question: String,
    deleting: Boolean,
    busy: Boolean,
    onKeep: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = question,
            style = CONTENT_DIRECTION,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            SheetButton(
                label = "Keep",
                tone = ButtonTone.Outline,
                enabled = !deleting,
                onClick = onKeep,
                modifier = Modifier.weight(1f),
            )
            SheetButton(
                label = "Delete",
                tone = ButtonTone.Destructive,
                enabled = !busy,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private enum class ButtonTone { Outline, DestructiveOutline, Destructive }

/**
 * A full-width button for the sheet's footer. At least 48 dp tall, so the drawn shape is itself
 * the touch target and its ripple sits on it. The red is the theme's error pair, not a literal.
 * Nothing shared fits: the app's primary button is accent-filled and has no outlined or
 * destructive form.
 */
@Composable
private fun SheetButton(
    label: String,
    tone: ButtonTone,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val (fill, border, text) = when (tone) {
        ButtonTone.Outline -> Triple(scheme.surface, colors.borderField, colors.iconPrimary)
        ButtonTone.DestructiveOutline ->
            Triple(Color.Transparent, scheme.error.copy(alpha = 0.3f), scheme.error)
        ButtonTone.Destructive -> Triple(scheme.error, scheme.error, scheme.onError)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else DISABLED_BUTTON_ALPHA)
            .clip(shape)
            .background(fill)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = text,
        )
    }
}

private const val DISABLED_BUTTON_ALPHA = 0.5f
