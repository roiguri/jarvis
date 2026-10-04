package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormField
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.floor

/**
 * What the card is *doing*, as opposed to where the tap got to — the four shapes seven render
 * states collapse into, because a form draws the same thing whether a tap has committed, is
 * awaiting or has timed out (rows collapsed, no control), and the same thing again whether it is
 * live, failed or refused (rows editable, control live). **There is no `CANCELLED`**: a form has
 * nothing to decline, which is why the contract narrows its `state` to two values and the design
 * has no K4.
 */
enum class FormPhase {
    /** Editable, with a live control. [BlockRenderState.Live] and both pre-resolution failures —
     * in none of them was anything accepted, so the card must stay usable (architecture §4). */
    OPEN,

    /** Collapsed, with no control at all. The submit is gone rather than dimmed, which is what
     * makes a second submit impossible rather than merely discouraged. */
    SENT,

    LOGGED,
    EXPIRED,
}

/**
 * The render state, read as one of this kind's four shapes.
 *
 * **Folding an unrecognised server state into [FormPhase.EXPIRED] is a pinned trade-off, and a
 * sharper one than the same choice on a confirmation.** Expired here does not merely say "nobody
 * decided" — it replaces every value on the card with a dash and states *nothing logged*, which is
 * a stronger claim than the truth (something happened, this build cannot name it). It is still the
 * safer of the two available lies: [FormPhase.LOGGED] would show the values under the word
 * "logged", asserting a record exists. Understating is recoverable; claiming a workout was written
 * down when it may not have been is not. Reachable in one real case — a phone a release behind a
 * hub that has grown the vocabulary.
 */
internal fun formPhase(render: BlockRenderState): FormPhase = when (render) {
    BlockRenderState.Live, BlockRenderState.Failed, BlockRenderState.OfflineRefused -> FormPhase.OPEN
    is BlockRenderState.Committed, is BlockRenderState.Awaiting, BlockRenderState.TimedOut -> FormPhase.SENT
    is BlockRenderState.Resolved -> when (render.serverState) {
        "logged" -> FormPhase.LOGGED
        "expired" -> FormPhase.EXPIRED
        else -> FormPhase.EXPIRED
    }
}

/**
 * The one action a form has, reserved rather than declared — a form's payload names no actions
 * because it has exactly one, and giving it a declared id would be a second name for one thing
 * (architecture §5, the same shape `confirmation` uses for `confirm`/`cancel`).
 */
private const val SUBMIT_ACTION_ID = "submit"

/**
 * How a half-filled form is written into saved instance state and read back — a flat list of
 * alternating `field_id` and text, which is the least a `Bundle` has to understand.
 *
 * **This is what makes K0's *"persisted · survives restart"* true, and it covers more than the
 * restart.** The chat list is keyed, so each row carries its own `SaveableStateProvider`: the same
 * mechanism that survives a rotation and a system-killed background process also survives the form
 * scrolling out of the list and back, which is the case that actually happens and the one a plain
 * `remember` was losing.
 *
 * **What it does not cover, deliberately** (architecture §10, `D51`): a swipe from recents, and a
 * cold start long after. A Room table would buy those two and cost a database version bump that
 * drops every cached message — an expensive answer to the rarest cases, and to the ones where the
 * loss costs least, since a form arrives prefilled and a dropped draft is a re-typed digit rather
 * than lost work.
 *
 * An odd-length list restores as `null` rather than by guessing. `null` means *could not restore*,
 * which sends the card back to the agent's defaults — the same place it starts from anyway, and
 * honest, where pairing off whatever survived would invent a draft nobody typed.
 */
internal val FORM_DRAFT_SAVER: Saver<SnapshotStateMap<String, String>, List<String>> = Saver(
    save = { draft -> draft.entries.flatMap { listOf(it.key, it.value) } },
    restore = { flat ->
        if (flat.size % 2 != 0) {
            null
        } else {
            mutableStateMapOf<String, String>().apply {
                for (i in flat.indices step 2) put(flat[i], flat[i + 1])
            }
        }
    },
)

/** What a row shows when nothing is known for it — every slot of an expired card, and any row
 * whose boxes are all empty. Never a blank space: an unfilled row and a row that happens to be
 * narrow would then look the same. */
private const val NO_VALUE = "—"

/**
 * What joins a row's boxes once collapsed to one line.
 *
 * **A separator, never an operator, and that is the whole of it.** The mock draws `8 × 60 kg`, and
 * the `×` asserts a relationship that holds in one domain and not others — reps and kilos multiply
 * where a systolic and a diastolic do not, and nothing in the payload tells a renderer which it is
 * looking at. How a row's values relate is vocabulary only the producer has, so this claims nothing
 * and lets each box state itself.
 *
 * The same glyph the subtitle uses between the agent's noun and the state phrase, which is a
 * knowing reuse rather than an oversight: one separator meaning *"and also"* in two places on one
 * card, against an operator that would be wrong outside the gym.
 */
private const val VALUE_SEPARATOR = " · "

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
internal fun formSubtitle(subtitle: String?, phase: FormPhase): String? {
    val phrase = when (phase) {
        FormPhase.OPEN -> "tap a field to log"
        FormPhase.SENT -> "sent"
        FormPhase.LOGGED -> null
        FormPhase.EXPIRED -> "not logged"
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
 * A row, collapsed to the single line a resolved card shows: **every filled box, each carrying its
 * own unit**, joined by [VALUE_SEPARATOR] — `8 reps · 60 kg`.
 *
 * **Keeping every unit is what makes this rule survive outside the mock's own domain**, and it is
 * also the only reading consistent with the contract: the hub *requires* a `unit` on every field of
 * a multi-field row, because two bare boxes are ambiguous to the eye and identical to a screen
 * reader that has only the row's label to work with. A collapse that kept only the last one would
 * discard exactly what that rule exists to preserve, and would do it at the moment the boxes are
 * gone and the text is all that is left.
 *
 * An empty box drops out with its unit, so emptying the kg box leaves `8 reps` rather than a bare
 * `8` or a unit naming a value nobody entered. A row with nothing in it at all is [NO_VALUE].
 */
internal fun formRowValue(row: FormRow, texts: Map<String, String>): String {
    val filled = row.fields.filter { !texts[it.fieldId].isNullOrBlank() }
    if (filled.isEmpty()) return NO_VALUE
    return filled.joinToString(VALUE_SEPARATOR) { field ->
        val text = texts.getValue(field.fieldId).trim()
        field.unit?.let { "$text $it" } ?: text
    }
}

/**
 * What the submit puts on the wire: **every declared `field_id`, never a subset.**
 *
 * The hub refuses a partial body, and the reason is the agent's: `null` means *seen and left
 * empty*, which is information, where a missing key would be ambiguous between that and something
 * lost on the way. So a blank box submits `JsonNull` rather than dropping out — the opposite of
 * what [formRowValue] does when it collapses a row for display, where an empty box has nothing to
 * show and is simply not shown.
 *
 * **A number keeps the shape it was typed in.** `8` submits as `8`, not `8.0`, because the hub
 * promises the agent a whole number arrives whole — and the only way to keep that promise is to
 * build the literal here rather than hand a `Double` to a serialiser. Text that survived the
 * filter but is not yet a number (`-`, `.`, a bare empty string) submits `null`: they are legal
 * things to be *typing*, and none of them is a value.
 */
internal fun formValues(rows: List<FormRow>, texts: Map<String, String>): JsonObject = buildJsonObject {
    rows.forEach { row ->
        row.fields.forEach { field ->
            val text = texts[field.fieldId].orEmpty().trim()
            val value: JsonPrimitive = when {
                text.isEmpty() -> JsonNull
                field is NumberFormField -> text.toDoubleOrNull()?.let(::numberPrimitive) ?: JsonNull
                else -> JsonPrimitive(text)
            }
            put(field.fieldId, value)
        }
    }
}

/** A whole number stays whole on the wire — the same rule [formatFormNumber] applies to what the
 * box *shows*, applied here to what it *sends*, so the two can never disagree. */
private fun numberPrimitive(value: Double): JsonPrimitive =
    if (value == floor(value) && abs(value) < 1e15) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

/**
 * What the hub recorded, read back as the text each box would have shown — or `null` when there is
 * nothing recorded, which is every form not yet submitted and every one submitted before the hub
 * began storing this.
 *
 * **`JsonNull` becomes the empty string, not the word "null".** An empty box submits `JsonNull`
 * because the hub refuses a partial body; read back, that is a box that was seen and left blank,
 * so it collapses out of a row exactly as an untouched one does.
 *
 * Everything else uses the primitive's own literal, so `8` reads back `8` — the number never
 * passes through a `Double` in either direction.
 */
internal fun formSubmittedTexts(values: Map<String, JsonPrimitive>?): Map<String, String>? =
    values?.mapValues { (_, value) -> if (value is JsonNull) "" else value.content }

private val ROW_GAP = 8.dp
private val UNIT_GAP = 4.dp
private val NUMBER_FIELD_WIDTH = 52.dp
private val FIELD_BOX_HEIGHT = 38.dp

/** A lone text box never shrinks below this beside its label; past it, the box takes a line of its
 * own. Narrower and a phrase like `plank 3×45s` would ellipsize before anyone had typed much. */
private val TEXT_FIELD_MIN_WIDTH = 96.dp

/** Between a wrapped row's label and what sits under it — tighter than [ROW_GAP] so the two lines
 * read as one row and not as two. The boxes' touch padding and the text's own leading add air. */
private val WRAPPED_LINE_GAP = 2.dp

/** The invisible box around a field. CLAUDE.md's floor, and the reason a box drawn at
 * [FIELD_BOX_HEIGHT] is not simply grown to meet it: a 48 dp *shape* would be a chunky control the
 * mock does not draw, where a 48 dp *target* around a 38 dp shape is the rule as written. */
private val FIELD_TOUCH_HEIGHT = 48.dp

private val FIELD_CORNER_RADIUS = 10.dp
private val FIELD_TEXT_PADDING_HORIZONTAL = 10.dp
private val EDITABLE_ROW_PADDING_VERTICAL = 4.dp
private val COLLAPSED_ROW_PADDING_VERTICAL = 8.dp
private val COLLAPSED_ROW_GAP = 12.dp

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
 * **Seven renders, from the design's own "Lifecycle — log-a-set block"** (`Jarvis Chat -
 * Blocks.dc.html`, projectId `9e8f2146-d1f6-48ed-9511-d23fdf626786`) — K0 (open), K1 (awaiting),
 * K2 (timed out), K3 (logged), K5 (expired), K6 (offline) and K7 (send failed). **There is no K4:**
 * the design's own words are that *"cancelled has no meaning for a form"*. One render past the
 * mock's own seven, inherited rather than invented: [BlockRenderState.Committed], which draws what
 * K1 draws — see the branch itself for why a form cannot give commit a render of its own the way a
 * confirmation can.
 *
 * **K7 deliberately carries no `Retry`, against what the mock draws.** `ActionErrorStrip` records
 * the reversal and the device that found it; a form sharpens it rather than merely repeating it,
 * because a retry would replay the values captured at the failed tap while the live button sends
 * whatever is in the boxes now. Two controls, two payloads, nothing on screen telling them apart.
 *
 * The mock draws the card 344 dp wide with 16 dp of padding where [BlockCard] ships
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
fun FormBlockCard(
    block: FormBlock,
    modifier: Modifier = Modifier,
    tapState: BlockTapState? = null,
    onTap: ((actionId: String, values: JsonObject?) -> Unit)? = null,
) {
    val colors = LocalJarvisColors.current
    val renderState = blockRenderState(block.state, tapState)
    val phase = formPhase(renderState)
    val expired = phase == FormPhase.EXPIRED

    val texts = rememberSaveable(
        block.payload.callbackId,
        // The saved entry's own name. The list already scopes saveable state per row, so a
        // generated key would be stable enough — this is here because `callback_id` *is* the
        // form's identity, and a draft named after the thing it belongs to cannot quietly follow
        // a row whose content changed underneath it.
        key = block.payload.callbackId,
        saver = FORM_DRAFT_SAVER,
    ) {
        mutableStateMapOf<String, String>().apply {
            block.payload.rows.forEach { row -> row.fields.forEach { put(it.fieldId, formFieldText(it)) } }
        }
    }
    // **Server truth first, exactly as `state` is.** What the hub recorded is what was actually
    // submitted; the draft is only this device's memory of typing it, and the defaults are the
    // agent's guess. A card restored on another device, or after this process died, has only the
    // last of those — which is why the hub stores the first.
    val collapsedTexts = formSubmittedTexts(block.values) ?: texts
    val errorStrip = when (renderState) {
        is BlockRenderState.Failed ->
            ActionErrorKind.FAILED to "Couldn't send - nothing was logged"
        is BlockRenderState.OfflineRefused ->
            ActionErrorKind.OFFLINE to "Can't send while offline - nothing was queued"
        else -> null
    }

    BlockCard(modifier = modifier, errorStrip = errorStrip) {
        Text(
            text = block.payload.title,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
        )
        val subtitle = formSubtitle(block.payload.subtitle, phase)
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
            if (phase == FormPhase.OPEN) {
                FormEditableRow(
                    row = row,
                    texts = texts,
                    // The open card has no footer rule to close it off, so its last row draws the
                    // closing hairline itself. Every other phase ends on a row that draws its own.
                    closing = index == block.payload.rows.lastIndex,
                )
            } else {
                FormCollapsedRow(
                    label = row.label,
                    value = if (expired) NO_VALUE else formRowValue(row, collapsedTexts),
                    expired = expired,
                )
            }
        }
        when (renderState) {
            // The live control, and the two failures that keep it: nothing was accepted in either,
            // so the same button is both the first attempt and the retry (architecture §4). It
            // sends whatever is in the boxes *now*, which is why no failure state stores a payload
            // to replay — see this file's own KDoc.
            is BlockRenderState.Live, is BlockRenderState.Failed, is BlockRenderState.OfflineRefused ->
                BlockPill(
                    text = block.payload.submitLabel,
                    background = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                    onClick = onTap?.let { tap ->
                        { tap(SUBMIT_ACTION_ID, formValues(block.payload.rows, texts)) }
                    },
                    fillWidth = true,
                    modifier = Modifier.fillMaxWidth().padding(top = SUBMIT_TOP_PADDING),
                )
            // Committed draws exactly what Awaiting does, where a confirmation draws its own inert
            // button row. A form has no such row to draw — its control is *removed* on submit, not
            // dimmed — so the choice is between the dots and a card with nothing under its rows,
            // and the gap reads as a stutter. What makes this safe is that this row and the
            // resolved footer below measure the same: a resolve fast enough to beat the grace is a
            // glyph-and-words swap at constant height, not the jump the confirmation card had to
            // avoid.
            is BlockRenderState.Committed, is BlockRenderState.Awaiting ->
                BlockAwaitingRow(tappedLabel = block.payload.submitLabel)
            is BlockRenderState.TimedOut -> BlockTimedOutRow()
            is BlockRenderState.Resolved ->
                FormResolvedFooter(logged = phase == FormPhase.LOGGED, subtitle = block.payload.subtitle)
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
 * K0's row: the name, then its boxes — on one line when they fit beside each other, and the boxes
 * dropped to a line of their own when they do not.
 *
 * **A row holding one free-text box lays out backwards from the rest**, and the mock draws it that
 * way for a reason a number row does not have: prose needs the width and a number does not, so the
 * label hugs its own words and the box takes what is left. Every other shape keeps the label
 * elastic with fixed-width boxes trailing it.
 *
 * **The boxes scroll sideways rather than wrap among themselves**, so a row with more boxes than a
 * card is wide still reads as one entry with its units beside their numbers, instead of a grid
 * whose second line could be mistaken for the next exercise.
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
    FormRowLayout(
        trailingMinWidth = if (loneTextField != null) TEXT_FIELD_MIN_WIDTH else null,
        gap = ROW_GAP,
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { rowRules(colors.borderCard, closing) }
            .padding(vertical = EDITABLE_ROW_PADDING_VERTICAL),
    ) {
        Text(
            text = row.label,
            fontSize = 15.sp,
            lineHeight = 18.75.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (loneTextField != null) {
            FormFieldBox(
                field = loneTextField,
                text = texts[loneTextField.fieldId].orEmpty(),
                onTextChange = { texts[loneTextField.fieldId] = it },
            )
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ROW_GAP),
            ) {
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
}

/**
 * Whether a row's label and its boxes share one line: the label at its **natural** width, not its
 * narrowest. Deciding on the narrowest would keep `Incline press` beside three boxes by breaking
 * it after `Incline` — a name chopped to make room for numbers, when a second line costs nothing.
 * [trailingWidth] is the boxes' own width, or a lone text box's floor, since that box grows into
 * whatever the label leaves.
 */
internal fun formRowFitsOneLine(labelWidth: Int, gap: Int, trailingWidth: Int, available: Int): Boolean =
    labelWidth + gap + trailingWidth <= available

/**
 * A row's label and what follows it, as two children — the boxes of an open card, or a collapsed
 * row's value. [trailingMinWidth] null is trailing content with a width of its own — label fills,
 * the trailing child keeps its width at the end; non-null is a lone text box that fills from that
 * floor, beside a label that hugs its words. Wrapped, each takes a full line — the label because it
 * then stands alone, the text box because the floor was a minimum, never a size. A collapsed value
 * wrapped is still one line and ellipsizes only past the card's whole width.
 *
 * [byBaseline] sits two lines of text on one baseline; boxes are centred on the label instead,
 * because a box's text baseline is not where the eye reads the box from.
 *
 * Custom rather than `FlowRow`: a weighted `FlowRow` child is measured at its narrowest when the
 * line is broken, which is exactly the decision [formRowFitsOneLine] exists to make the other way.
 */
@Composable
private fun FormRowLayout(
    trailingMinWidth: Dp?,
    gap: Dp,
    modifier: Modifier = Modifier,
    byBaseline: Boolean = false,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val (label, trailing) = measurables
        val available = constraints.maxWidth
        val gap = gap.roundToPx()
        val labelWidth = label.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(available)
        val fixedTrailing = if (trailingMinWidth == null) trailing.measure(Constraints(maxWidth = available)) else null
        val trailingWidth = fixedTrailing?.width ?: trailingMinWidth!!.roundToPx().coerceAtMost(available)

        if (formRowFitsOneLine(labelWidth, gap, trailingWidth, available)) {
            val labelPlaced: Placeable
            val trailingPlaced: Placeable
            if (fixedTrailing != null) {
                trailingPlaced = fixedTrailing
                labelPlaced = label.measure(Constraints.fixedWidth(available - gap - fixedTrailing.width))
            } else {
                labelPlaced = label.measure(Constraints.fixedWidth(labelWidth))
                trailingPlaced = trailing.measure(Constraints.fixedWidth(available - gap - labelWidth))
            }
            val labelY: Int
            val trailingY: Int
            if (byBaseline) {
                val baseline = maxOf(labelPlaced[FirstBaseline], trailingPlaced[FirstBaseline])
                labelY = baseline - labelPlaced[FirstBaseline]
                trailingY = baseline - trailingPlaced[FirstBaseline]
            } else {
                val tallest = maxOf(labelPlaced.height, trailingPlaced.height)
                labelY = (tallest - labelPlaced.height) / 2
                trailingY = (tallest - trailingPlaced.height) / 2
            }
            val height = maxOf(labelY + labelPlaced.height, trailingY + trailingPlaced.height)
            layout(available, height) {
                labelPlaced.place(0, labelY)
                trailingPlaced.place(available - trailingPlaced.width, trailingY)
            }
        } else {
            val labelPlaced = label.measure(Constraints.fixedWidth(available))
            val trailingPlaced = fixedTrailing ?: trailing.measure(Constraints.fixedWidth(available))
            val lineGap = WRAPPED_LINE_GAP.roundToPx()
            layout(available, labelPlaced.height + lineGap + trailingPlaced.height) {
                labelPlaced.place(0, 0)
                trailingPlaced.place(0, labelPlaced.height + lineGap)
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
 * K3's and K5's row: the name and one line for everything that was in it — beside the name when
 * both fit at their natural widths, under it when they do not, the same rule the open card's row
 * follows. Capping the value beside the name instead would ellipsize `10 × 42.5 kg · 90 s` on a
 * card with room for all of it one line down.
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
    FormRowLayout(
        trailingMinWidth = null,
        gap = COLLAPSED_ROW_GAP,
        byBaseline = true,
        modifier = modifier
            .fillMaxWidth()
            .drawBehind { rowRules(colors.borderCard, closing = false) }
            .padding(vertical = COLLAPSED_ROW_PADDING_VERTICAL),
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            lineHeight = 18.75.sp,
            fontWeight = FontWeight.Bold,
            color = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = if (expired) colors.textTertiary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
    logged: Boolean,
    subtitle: String?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    BlockResolvedFooter(
        verb = if (logged) "logged" else "Expired - nothing logged",
        verbColor = colors.textSecondary,
        dashed = !logged,
        chipText = subtitle?.takeIf { logged && it.isNotBlank() },
        modifier = modifier,
        glyph = {
            if (logged) {
                BlockCheckGlyph(
                    fill = MaterialTheme.colorScheme.primary,
                    check = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                BlockExpiredGlyph()
            }
        },
    )
}
