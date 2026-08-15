package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormField
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.abs
import kotlin.math.floor

/**
 * The two states a form actually reaches, and there is no third. **A form has nothing to decline**,
 * so unlike a confirmation there is no `cancelled` here — the contract narrows `state` to these two
 * for exactly that reason.
 */
enum class FormOutcome { LOGGED, EXPIRED }

/**
 * `null` is handled by [blockRenderState] itself; today's hub only ever sends `logged | expired`.
 * The `else` branch keeps this total against the wider `String?` the client decodes into, which is
 * reachable in one real case: a phone a release behind a hub that has grown the vocabulary.
 *
 * **Folding an unrecognised value into [FormOutcome.EXPIRED] is a pinned trade-off, and a sharper
 * one than the same choice on a confirmation.** Expired here does not merely say "nobody decided" —
 * it replaces every value on the card with a dash and states *nothing logged*, which is a stronger
 * claim than the truth (something happened, this build cannot name it). It is still the safer of
 * the two available lies: [FormOutcome.LOGGED] would show the values under the word "logged",
 * asserting a record exists. Understating is recoverable; claiming a workout was written down when
 * it may not have been is not.
 */
internal fun formOutcomeFor(state: String): FormOutcome = when (state) {
    "logged" -> FormOutcome.LOGGED
    "expired" -> FormOutcome.EXPIRED
    else -> FormOutcome.EXPIRED
}

/** What a row shows when nothing is known for it — every slot of an expired card, and any row
 * whose boxes are all empty. Never a blank space: an unfilled row and a row that happens to be
 * narrow would then look the same. */
private const val NO_VALUE = "—"

/** How a row's boxes read once collapsed to one line. `8 × 60 kg` — the mock's own glyph, not a
 * lowercase `x`. */
private const val VALUE_SEPARATOR = " × "

/**
 * The line under the title: the agent's own [subtitle] with the renderer's state phrase after it.
 *
 * **The split is deliberate and load-bearing.** `4 exercises` is domain vocabulary only the
 * producer can write — it cannot be composed from `rows.size`, which would give `4 rows` and be
 * wrong the moment a form collects something that is not an exercise. The phrase after the dot is
 * pure state and never the agent's. Either half may be absent: `logged` adds no phrase (the footer
 * already names the outcome), and a form that sent no subtitle gets the phrase alone rather than a
 * dangling separator.
 */
internal fun formSubtitle(subtitle: String?, outcome: FormOutcome?): String? {
    val phrase = when (outcome) {
        null -> "tap a field to log"
        FormOutcome.LOGGED -> null
        FormOutcome.EXPIRED -> "not logged"
    }
    val parts = listOfNotNull(subtitle?.takeIf { it.isNotBlank() }, phrase)
    return parts.joinToString(" · ").takeIf { it.isNotEmpty() }
}

/**
 * A number default's own text. **The `.0` a whole number picks up on the way in is dropped here
 * rather than avoided at the type**: `60` arrives as `60.0` because the wire type is a float, and
 * a box reading `60.0 kg` where the agent wrote `60` would be the renderer inventing a precision
 * the producer never claimed.
 */
internal fun formatFormNumber(value: Double): String =
    if (value == floor(value) && abs(value) < 1e15) value.toLong().toString() else value.toString()

/** The text a box opens holding — the field's own prepopulation, or empty when it has none. */
internal fun formFieldText(field: FormField): String = when (field) {
    is TextFormField -> field.default.orEmpty()
    is NumberFormField -> field.default?.let(::formatFormNumber).orEmpty()
}

/**
 * Every string a number box may hold *on the way to* a number, including the ones that are not one
 * yet. `-`, `1.` and `` are all legal keystrokes toward a value, so refusing them would make the
 * box impossible to type into rather than merely strict.
 *
 * **This is a filter, not a validator, and that distinction is what lets this card ship with no
 * field-level error state at all.** An unparseable value is never *reached*, so there is nothing to
 * report and nowhere to report it — the design draws no error slot on a field, and inventing one
 * would be answering a question the input model has already closed.
 */
private val NUMBER_INPUT = Regex("""-?\d*\.?\d*""")

internal fun acceptsFormNumberInput(candidate: String): Boolean = NUMBER_INPUT.matches(candidate)

/**
 * A row, collapsed to the single line a resolved card shows: its filled boxes joined, then the
 * unit of the last one that had something in it.
 *
 * **Only the trailing unit survives, and that is what makes the design's own strings fall out
 * rather than be special-cased** — `8` reps and `60` kg collapse to `8 × 60 kg`, where repeating
 * every unit would give `8 reps × 60 kg`. The unit comes from the last *filled* field rather than
 * the last declared one, so emptying the kg box yields `8 reps` and not a bare `8` wearing a unit
 * that belongs to a box with nothing in it.
 */
internal fun formRowValue(row: FormRow, texts: Map<String, String>): String {
    val filled = row.fields.filter { !texts[it.fieldId].isNullOrBlank() }
    if (filled.isEmpty()) return NO_VALUE
    val joined = filled.joinToString(VALUE_SEPARATOR) { texts.getValue(it.fieldId).trim() }
    return filled.last().unit?.let { "$joined $it" } ?: joined
}

private val ROW_GAP = 8.dp
private val UNIT_GAP = 4.dp
private val NUMBER_FIELD_WIDTH = 52.dp
private val FIELD_BOX_HEIGHT = 38.dp

/** The invisible box around a field. CLAUDE.md's floor, and the reason a box drawn at
 * [FIELD_BOX_HEIGHT] is not simply grown to meet it: a 48 dp *shape* would be a chunky control the
 * mock does not draw, where a 48 dp *target* around a 38 dp shape is the rule as written. */
private val FIELD_TOUCH_HEIGHT = 48.dp

private val FIELD_CORNER_RADIUS = 10.dp
private val FIELD_TEXT_PADDING_HORIZONTAL = 10.dp
private val EDITABLE_ROW_PADDING_VERTICAL = 4.dp
private val COLLAPSED_ROW_PADDING_VERTICAL = 8.dp
private val COLLAPSED_ROW_GAP = 12.dp

/** A collapsed row's value is unweighted, so without a cap a long one would take the whole row and
 * leave the label measuring zero — worse than the ellipsis a cap costs, because a row with no name
 * says nothing at all. */
private val COLLAPSED_VALUE_MAX_WIDTH = 150.dp

private val SUBMIT_TOP_PADDING = 14.dp
private val SUBTITLE_TOP_PADDING = 2.dp
private val TITLE_BLOCK_BOTTOM_PADDING = 12.dp

/**
 * A form, drawn on the shared [BlockCard] — rows of boxes to correct and one control to send them.
 *
 * **What this file owns and the shared chrome does not:** the two-word outcome vocabulary
 * (`logged`/`expired`), the state phrase appended to the agent's subtitle, the row's own two
 * layouts — editable and collapsed — and the boxes themselves. The container, the pill, the
 * resolved footer and both its glyphs are shared, because they describe where a *tap* got to or
 * what the block system as a whole has words for, rather than what a form collects.
 *
 * **The boxes are this file's and deliberately not `JarvisTextField`.** That is onboarding's
 * labelled field — a caption above a full-width input; these are unlabelled 38 dp boxes with the
 * unit outside them and the row's label to their left. A different job, not a different skin.
 *
 * **Nothing here renders through `RichText`.** A form payload carries no prose at all — its title
 * and subtitle are short labels, its row labels are names — so the sentence introducing a form
 * rides on the message's own `text`, where markdown already applies.
 *
 * **The draft is keyed on `callback_id`, not on the block.** A form is one live decision and that
 * id names it, so a resolution arriving over SSE — which replaces the block object — leaves what
 * was typed in place rather than resetting every box to the agent's defaults underneath the word
 * "logged". Held in composition only; nothing is written down yet, so a form typed into and then
 * scrolled far enough away comes back holding its defaults.
 *
 * **A restored `logged` card shows this device's own draft, and falls back to the defaults when
 * there is none.** The block's payload carries what the agent *proposed*, never what was
 * submitted — the hub stores a resolution as a state, not as data — so a form logged on another
 * device, or before this process started, draws the agent's guesses under the word "logged". The
 * values are right in the common case and the card never claims more than "this is what was
 * asked for", but it is not a receipt and must not be read as one.
 *
 * **Three renders, from the design's own "Lifecycle — log-a-set block"** (`Jarvis Chat -
 * Blocks.dc.html`, projectId `9e8f2146-d1f6-48ed-9511-d23fdf626786`) — K0 (open), K3 (logged) and
 * K5 (expired). The mock draws the card 344 dp wide with 16 dp of padding where [BlockCard] ships
 * 330 dp and 18 dp; the shared container wins, because a second block kind that sits a hair wider
 * than the first reads as a mistake in the thread rather than as a distinction.
 *
 * **Colours with no exact token, listed rather than given fresh hexes** (`Color.kt`), mock value
 * first: a collapsed row's value and the `logged` verb — mock `#4A443C` → `textSecondary`
 * (`#8A8072`), the same substitution the confirmation footer already makes for the same mock
 * value; an expired card's title, labels and verb — mock `#6E655A` → `textSecondary`; the row
 * hairlines — mock `rgba(28,24,21,.07)` → `borderCard` (`.078`), which also collapses the mock's
 * hair of difference between a row rule and the footer's `.08` one. Every other colour is an
 * exact existing token: the box fill and border (`background`/`borderGhost`), the focused box
 * (`primary`/`surface`), the unit (`textTertiary`), the submit pill (`primary`/`onPrimary`).
 */
@Composable
fun FormBlockCard(block: FormBlock, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val outcome = (blockRenderState(block.state) as? BlockRenderState.Resolved)
        ?.let { formOutcomeFor(it.serverState) }
    val expired = outcome == FormOutcome.EXPIRED

    val texts = remember(block.payload.callbackId) {
        mutableStateMapOf<String, String>().apply {
            block.payload.rows.forEach { row -> row.fields.forEach { put(it.fieldId, formFieldText(it)) } }
        }
    }

    BlockCard(modifier = modifier) {
        Text(
            text = block.payload.title,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
        )
        val subtitle = formSubtitle(block.payload.subtitle, outcome)
        Text(
            text = subtitle.orEmpty(),
            fontSize = 13.sp,
            color = colors.textSecondary,
            modifier = Modifier.padding(
                top = if (subtitle != null) SUBTITLE_TOP_PADDING else 0.dp,
                bottom = TITLE_BLOCK_BOTTOM_PADDING,
            ),
        )
        block.payload.rows.forEachIndexed { index, row ->
            if (outcome == null) {
                FormEditableRow(
                    row = row,
                    texts = texts,
                    // The open card has no footer rule to close it off, so its last row draws the
                    // closing hairline itself. A resolved one never needs this: the footer's own
                    // rule is that line.
                    closing = index == block.payload.rows.lastIndex,
                )
            } else {
                FormCollapsedRow(
                    label = row.label,
                    value = if (expired) NO_VALUE else formRowValue(row, texts),
                    expired = expired,
                )
            }
        }
        when (outcome) {
            null -> BlockPill(
                text = block.payload.submitLabel,
                background = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
                onClick = null,
                fillWidth = true,
                modifier = Modifier.fillMaxWidth().padding(top = SUBMIT_TOP_PADDING),
            )
            else -> FormResolvedFooter(outcome = outcome, subtitle = block.payload.subtitle)
        }
    }
}

/** Every row's own top hairline, and the closing one the open card's last row carries. Drawn
 * rather than laid out as a divider so a row's height stays the height of what is in it. */
private fun DrawScope.rowRules(color: Color, closing: Boolean) {
    val stroke = 1.dp.toPx()
    drawLine(color, Offset(0f, 0f), Offset(size.width, 0f), stroke)
    if (closing) {
        val y = size.height - stroke / 2f
        drawLine(color, Offset(0f, y), Offset(size.width, y), stroke)
    }
}

/**
 * K0's row: the name, then its boxes.
 *
 * **A row holding one free-text box lays out backwards from the rest**, and the mock draws it that
 * way for a reason a number row does not have: prose needs the width and a number does not, so the
 * label hugs its own words and the box takes what is left. Every other shape keeps the label
 * elastic with fixed-width boxes trailing it.
 */
@Composable
private fun FormEditableRow(
    row: FormRow,
    texts: SnapshotStateMap<String, String>,
    closing: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val loneTextField = row.fields.singleOrNull() as? TextFormField
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { rowRules(colors.borderCard, closing) }
            .padding(vertical = EDITABLE_ROW_PADDING_VERTICAL),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        Text(
            text = row.label,
            fontSize = 15.sp,
            lineHeight = 18.75.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = if (loneTextField != null) Modifier else Modifier.weight(1f),
        )
        if (loneTextField != null) {
            FormFieldBox(
                field = loneTextField,
                text = texts[loneTextField.fieldId].orEmpty(),
                onTextChange = { texts[loneTextField.fieldId] = it },
                modifier = Modifier.weight(1f),
            )
        } else {
            row.fields.forEach { field ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(UNIT_GAP),
                ) {
                    FormFieldBox(
                        field = field,
                        text = texts[field.fieldId].orEmpty(),
                        onTextChange = { texts[field.fieldId] = it },
                        modifier = Modifier.width(NUMBER_FIELD_WIDTH),
                    )
                    field.unit?.let {
                        Text(text = it, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = colors.textTertiary)
                    }
                }
            }
        }
    }
}

/**
 * One box.
 *
 * **The drawn shape is painted, not laid out** — the node is [FIELD_TOUCH_HEIGHT] so every pixel
 * of the touch floor focuses the field, while [drawBehind] insets the rounded rect to
 * [FIELD_BOX_HEIGHT] so the shape the eye sees stays the mock's. Sizing the box itself and
 * centring it inside a taller parent would have given the opposite and wrong result: a 38 dp
 * target inside a 48 dp box, with the 10 dp of air around it dead to the touch.
 *
 * **CLAUDE.md's paired rule is answered here, not skipped.** A field's press feedback is not a
 * ripple but the focus border, and it is drawn on the inset shape rather than on the target's
 * rectangle — which is the same failure the pill's `indication = null` split exists to prevent,
 * arriving through a different mechanism. Both halves therefore hold: the target is the full 48 dp,
 * and the feedback is on the drawn box.
 *
 * A number box refuses a keystroke that would make it unparseable rather than accepting one and
 * reporting it — see [acceptsFormNumberInput].
 */
@Composable
private fun FormFieldBox(
    field: FormField,
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val numeric = field is NumberFormField
    val fill = if (focused) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.background
    val borderColor = if (focused) MaterialTheme.colorScheme.primary else colors.borderGhost
    val borderWidth = if (focused) 1.5.dp else 1.dp

    BasicTextField(
        value = text,
        onValueChange = { candidate -> if (!numeric || acceptsFormNumberInput(candidate)) onTextChange(candidate) },
        modifier = modifier
            .height(FIELD_TOUCH_HEIGHT)
            .drawBehind {
                val boxHeight = FIELD_BOX_HEIGHT.toPx()
                val top = (size.height - boxHeight) / 2f
                val corner = CornerRadius(FIELD_CORNER_RADIUS.toPx())
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, boxHeight),
                    cornerRadius = corner,
                )
                val inset = borderWidth.toPx() / 2f
                drawRoundRect(
                    color = borderColor,
                    topLeft = Offset(inset, top + inset),
                    size = Size(size.width - inset * 2f, boxHeight - inset * 2f),
                    cornerRadius = corner,
                    style = Stroke(borderWidth.toPx()),
                )
            },
        textStyle = TextStyle(
            fontSize = if (numeric) 15.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = if (numeric) TextAlign.Center else TextAlign.Start,
        ),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        interactionSource = interactionSource,
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (numeric) 0.dp else FIELD_TEXT_PADDING_HORIZONTAL),
                contentAlignment = if (numeric) Alignment.Center else Alignment.CenterStart,
            ) {
                innerTextField()
            }
        },
    )
}

/**
 * K3's and K5's row: the name and one line for everything that was in it.
 *
 * The whole row goes quiet when [expired] — label and value both — rather than only the value.
 * Greying the number alone would read as one missing entry in a card that still stands; greying
 * the row says the card as a whole is a record of nothing.
 */
@Composable
private fun FormCollapsedRow(
    label: String,
    value: String,
    expired: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { rowRules(colors.borderCard, closing = false) }
            .padding(vertical = COLLAPSED_ROW_PADDING_VERTICAL),
        horizontalArrangement = Arrangement.spacedBy(COLLAPSED_ROW_GAP),
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            lineHeight = 18.75.sp,
            fontWeight = FontWeight.Bold,
            color = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alignByBaseline(),
        )
        Text(
            text = value,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (expired) colors.textTertiary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = COLLAPSED_VALUE_MAX_WIDTH).alignByBaseline(),
        )
    }
}

/**
 * A form's own reading of the shared resolved footer.
 *
 * **The chip echoes the agent's [subtitle], not a control's label** — a confirmation resolves to
 * *which button was pressed*, where a form resolves to *what was filled in*, and `4 exercises` is
 * the only phrase in the payload that names that. `logged` carries it; expiry carries nothing,
 * because there is no submission to name, which is the same absence the dashed rule and the hollow
 * glyph already state on two other axes.
 */
@Composable
private fun FormResolvedFooter(
    outcome: FormOutcome,
    subtitle: String?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    BlockResolvedFooter(
        verb = when (outcome) {
            FormOutcome.LOGGED -> "logged"
            FormOutcome.EXPIRED -> "Expired - nothing logged"
        },
        verbColor = colors.textSecondary,
        dashed = outcome == FormOutcome.EXPIRED,
        chipText = when (outcome) {
            FormOutcome.LOGGED -> subtitle?.takeIf { it.isNotBlank() }
            FormOutcome.EXPIRED -> null
        },
        modifier = modifier,
        glyph = {
            when (outcome) {
                FormOutcome.LOGGED -> BlockCheckGlyph(
                    fill = MaterialTheme.colorScheme.primary,
                    check = MaterialTheme.colorScheme.onPrimary,
                )
                FormOutcome.EXPIRED -> BlockExpiredGlyph()
            }
        },
    )
}
