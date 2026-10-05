package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    onSetStatus: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BottomDrawer(title = sheet.title, subtitle = sheet.kicker, onDismiss = onDismiss) {
        // The drawer is a window of its own, above the page, so a toast on the page would sit
        // under its scrim. This one is drawn inside it and is the only one shown while it is open.
        Box(modifier = Modifier.weight(1f, fill = false)) {
            SheetContent(sheet, onSetStatus)
            ActionToastHost(toast, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        }
    }
}

@Composable
private fun SheetContent(sheet: ItemSheet, onSetStatus: (String) -> Unit) {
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
                StatusButtons(editor, onSetStatus)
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
        if (sheet.fields.isNotEmpty()) FieldsCard(sheet.fields, colors)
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
private fun StatusButtons(editor: StatusEditor, onSetStatus: (String) -> Unit) {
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
                    .clip(shape)
                    .background(if (option.current) accent else MaterialTheme.colorScheme.background)
                    .border(1.dp, if (option.current) accent else colors.borderField, shape)
                    // Selectable, so the current state reads as selected rather than disabled; its
                    // tap does nothing, since it is already what the item is.
                    .selectable(
                        selected = option.current,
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

/** The fields as a table: a label on the left, its value on the right. */
@Composable
private fun FieldsCard(fields: List<SheetField>, colors: JarvisColors) {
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
    }
}
