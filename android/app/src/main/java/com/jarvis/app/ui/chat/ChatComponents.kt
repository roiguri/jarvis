package com.jarvis.app.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Size
import coil3.ImageLoader
import com.jarvis.app.R
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.UnknownBlock
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.chat.attachments.AttachmentSlot
import com.jarvis.app.ui.chat.attachments.GalleryItem
import com.jarvis.app.ui.chat.attachments.PendingAttachmentSlot
import com.jarvis.app.ui.chat.blocks.ConfirmationBlockCard
import com.jarvis.app.ui.chat.blocks.FormBlockCard
import com.jarvis.app.ui.chat.blocks.BlockTapState
import com.jarvis.app.ui.chat.blocks.UnknownBlockChip
import com.jarvis.app.ui.components.MARK_CANVAS
import com.jarvis.app.ui.components.RetryGlyph
import com.jarvis.app.ui.components.TOP_BAR_TITLE_SIZE
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.components.UnreadBadge
import com.jarvis.app.ui.richtext.RichText
import com.jarvis.app.ui.live.LiveCallChip
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.serialization.json.JsonObject

/** The narrowest a sent bubble gets when it carries a link card. */
private val BUBBLE_CARD_MIN_WIDTH = 260.dp

/**
 * The chat screen's parts, built from the canonical design.
 *
 * Colour comes only from the theme — no raw hex anywhere under the ui package. That
 * rule is what makes an accent change a one-constant edit.
 *
 * (Do not write that rule as a slash-star glob in a KDoc: Kotlin block comments
 * NEST, so the slash-star inside it opens a second comment and silently swallows
 * the rest of the file. It cost a build here.)
 */

/**
 * The message list's horizontal inset. Shared between the `LazyColumn` padding in `ChatScreen`
 * and the unread band's full-bleed, so the band undoes exactly the inset the list applies.
 */
internal val CHAT_LIST_HORIZONTAL_INSET = 16.dp

/**
 * Top bar: the menu on the leading edge, the wordmark and the app's own mark on the trailing
 * one, on the shared [TopBar] housing (height, inset handling, horizontal padding).
 *
 * **The menu button leads because the drawer it opens arrives from that same edge.** A control
 * on one side opening a panel from the other makes the button and the panel disagree about which
 * edge the menu lives on, and the gesture people reach for next is the wrong one.
 *
 * **The mark is `jarvis_mark`, the same artwork as the launcher icon's foreground, not a re-crop
 * of the source art** — the face in the app has to be the face on the home screen. It sits
 * straight on the page with no circle: the artwork's ground is the window paper in both themes,
 * so a disc drawn behind it would be invisible anyway — and a ring around it turned out to be a border in search of a
 * reason. It stays the outermost thing on its side, so the wordmark reads inward from it.
 *
 * [MARK_CANVAS] sets the mark's size and nothing else. It used to set the bar's content height as
 * well, which is how this bar ended up 13dp taller than every app's — [TopBar] owns that now, and
 * the mark is sized to sit inside it.
 */
@Composable
fun ChatTopBar(onOpenDrawer: () -> Unit, onOpenSearch: () -> Unit) {
    val colors = LocalJarvisColors.current
    TopBar(
        // The page's own colour, painted rather than left transparent. Visually identical — the
        // screen behind is this colour — but the bar now casts a shadow, and a shadow cast by a
        // transparent shape shows through the bar that cast it.
        backgroundColor = MaterialTheme.colorScheme.background,
    ) {
        // Both controls in one child, so the bar's SpaceBetween still has two things to
        // push apart rather than three to spread evenly.
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onOpenDrawer,
                // 48dp: the app's touch-target floor. The icon glyph itself stays small; only
                // the tappable box grows.
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Menu,
                    contentDescription = "Menu",
                    tint = colors.textSecondary,
                )
            }
            // Beside the menu rather than beside the wordmark. The design board draws this
            // bar mirrored — identity leading, controls trailing — but it puts search next to
            // the menu in both places it appears, and that relationship is what survives the
            // mirroring this bar already applied for the drawer's sake.
            IconButton(onClick = onOpenSearch, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Search",
                    tint = colors.textSecondary,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            LiveCallChip(modifier = Modifier.padding(end = 8.dp))
            Text(
                text = "Jarvis",
                fontSize = TOP_BAR_TITLE_SIZE,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            // On a cold start into Chat this icon is what the system splash's own centered icon
            // dissolves onto as the splash fades out (see MainActivity) — same artwork on the same
            // paper in both themes, so the hand-off is seamless with nothing here to animate.
            Image(
                painter = painterResource(R.drawable.jarvis_mark),
                contentDescription = null,
                modifier = Modifier.size(MARK_CANVAS),
            )
        }
    }
}

/**
 * One message.
 *
 * The user gets a pill; Jarvis gets flat text with no container. That asymmetry is
 * the design's, and it is deliberate: the agent's words are the page, not a quotation
 * on it — and it is also what makes a "You" / "Jarvis" label above each message
 * redundant. The shape already says who is speaking. The design drew the labels; they
 * are cut, because two signals for one fact is one too many.
 *
 * [role] is [com.jarvis.app.data.cache.CachedMessage.role] — `"user"` or `"assistant"` —
 * not a typed enum: this row renders straight off the cache. [text] renders as markdown
 * via [RichText]; [localId] is [com.jarvis.app.data.cache.CachedMessage.localId], its
 * cache key.
 *
 * [sendState] drives the delivery mark under a **user** message: a clock while it is
 * QUEUED on the device, a ✓ once the hub has it (SENT), and a retry badge beside the bubble
 * plus a "Not delivered · Discard" footer if the hub rejected it (FAILED). Null on Jarvis's
 * messages — they carry no such mark.
 *
 * [isSelected] draws the selection band behind this row's content — see [selectedTint], attached
 * to this same [Column]'s own modifier chain so it cannot disturb the alignment [isUser] already
 * decides (a wrapping `Box` here previously did, silently, by defaulting every row to its own
 * `TopStart` regardless of [isUser] — the tint must never again arrive via a new aligning parent).
 * [mergeAbove]/[mergeBelow] name which of this row's own edges border an ALSO-selected
 * neighbour, so [selectedTint] can bridge that gap from exactly one side — see its own KDoc for
 * why never both.
 *
 * [onLongPress] is the selection entry point while nothing is selected yet. [selectionActive]
 * and [onTap] are what selection turns an ordinary tap into once it is: the gesture detector
 * below wires `onTap` only while [selectionActive] holds, so an inactive tap keeps the proven
 * long-press-only shape (no `onTap`/`onPress` at all — a quick tap-release is consumed, if at
 * all, by [RichText]'s own link handling further down the tree first, since the Main
 * pointer-event pass visits a descendant before its ancestor), and an active tap toggles this
 * row without needing a second gesture path.
 *
 * [attachments] renders below the text, above where `blocks` will land (architecture §5) via
 * [AttachmentSlot], which owns the kind→cell mapping. A blank [text] alongside a non-empty
 * [attachments] renders no text pill at all rather than an empty one — the one place this row
 * treats `text` as possibly absent. [baseUrl] and [imageLoader] are what an image cell needs
 * to fetch its bytes: the URL is built client-side (architecture §6) and the loader carries
 * the auth interceptor. [audioPlayback] is threaded down to a voice-note cell the same way —
 * see [AudioPlaybackController]'s own doc for why it lives above this row rather than in it.
 * [onMediaTap] opens the fullscreen gallery pager for a tapped photo or video
 * cell, at that item's own position among this message's other photos and videos — owned by
 * `ChatScreen`, above this row, so every row's media opens the same viewer instance rather
 * than each owning one.
 *
 * [pendingAttachments] renders in [attachments]'s place whenever the hub has not (yet, or ever)
 * minted real ids for a user message — QUEUED or FAILED alike — via [PendingAttachmentSlot],
 * over the local `content://` URIs rather than an authed hub fetch, with a progress ring while
 * each part uploads. The ring itself stops once [sendState] is FAILED (nothing left to show
 * progress on), which is why [PendingAttachmentSlot] is told that state alongside the picks.
 * Ignored once [attachments] is non-empty: the hub's own echo always wins, and by then
 * `MessageCache.adopt` has already emptied [pendingAttachments] anyway.
 *
 * [blocks] renders after [attachments], each element on its own — never composed into one
 * surface with `text` or the attachments above it, since a block's own payload already carries
 * everything it needs to draw (architecture §5). The kinds this app has renderers for are
 * [ConfirmationBlock] and [FormBlock]; every other kind decodes to an opaque [UnknownBlock] and
 * draws its own `summary` here as plain text — never through [RichText]'s markdown, since a
 * summary is not markdown — followed by [UnknownBlockChip], the honest stand-in for a block this
 * build cannot draw. [blockTapState]/[onBlockTap] carry the tap state of whichever kind this row
 * draws through to that kind's card; both are already scoped to *this* row's own block by the
 * caller, since at most one interactive block may ride one message (architecture §5), so this row
 * never needs to key either by anything of its own. **[onBlockTap]'s `values` is the tapped block's
 * own collected data**, and only a kind that declares fields ever has any — the hub refuses it on
 * any other, so a confirmation passes `null` rather than an empty object.
 */
@Composable
fun MessageRow(
    role: String,
    text: String,
    localId: Long,
    imageLoader: ImageLoader,
    fileDownloader: AttachmentFileDownloader,
    audioPlayback: AudioPlaybackController,
    modifier: Modifier = Modifier,
    time: String? = null,
    source: String? = null,
    sendState: SendState? = null,
    onRetry: (() -> Unit)? = null,
    onDiscardRequest: (() -> Unit)? = null,
    isSelected: Boolean = false,
    /**
     * A landed search hit's pick-out, 0..1 so its exit can *animate* — a tint that vanishes in
     * one frame reads as a glitch, not a dismissal. Drawn with the selection's own tint so the
     * thread keeps one highlight language; [isSelected] stays a plain Boolean because selection
     * has never animated and this must not change that.
     */
    highlightAlpha: Float = 0f,
    selectionActive: Boolean = false,
    mergeAbove: Boolean = false,
    mergeBelow: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    onTap: (() -> Unit)? = null,
    attachments: List<Attachment> = emptyList(),
    pendingAttachments: List<PendingAttachment> = emptyList(),
    blocks: List<Block> = emptyList(),
    baseUrl: String? = null,
    onMediaTap: ((items: List<GalleryItem>, startIndex: Int) -> Unit)? = null,
    blockTapState: BlockTapState? = null,
    onBlockTap: ((actionId: String, values: JsonObject?) -> Unit)? = null,
    /** Whether the message has an unexpired pin — draws the *Pinned* mark beside the time. */
    pinned: Boolean = false,
    /** The message this one answers, drawn at the top of the bubble — only on a user's own message. */
    replyTo: ReplyQuote? = null,
    /** Opens the message [replyTo] answers; ignored while selection is active. */
    onQuoteTap: (() -> Unit)? = null,
    /**
     * Starts a reply to this message when it is dragged toward the middle past the threshold.
     * Null where `Reply` would not be offered; the drag is also off while selection is active.
     */
    onReplySwipe: (() -> Unit)? = null,
) {
    val colors = LocalJarvisColors.current
    val isUser = role == "user"
    val swipe = rememberReplySwipe(
        isUser = isUser,
        enabled = replySwipeEnabled(selectionActive, onReplySwipe != null),
        onReply = { onReplySwipe?.invoke() },
    )
    val quoteClick = quoteTapHandler(selectionActive, onQuoteTap)
    val currentOnLongPress = rememberUpdatedState(onLongPress)
    val currentOnTap = rememberUpdatedState(onTap)
    // The row's own trailing gap to the next message — computed once here rather than at each
    // call site, since [selectedTint]'s bridge needs to extend by exactly this amount to reach
    // the next row's node with no shortfall and no overshoot into it.
    val trailingGap = if (time != null) 8.dp else 22.dp

    Column(
        modifier = modifier
            .fillMaxWidth()
            // The timestamp is ~15dp of its own, so it cannot simply be added on top of
            // the old 22dp gap or every message drifts twice as far from the next. The
            // stamp takes over most of the spacing it occupies; what remains keeps the
            // rhythm the thread already had. A row with no time (a message whose
            // `created_at` could not be parsed) keeps the original gap rather than
            // collapsing.
            .padding(bottom = trailingGap)
            // Both ADDED AFTER the bottom padding above, not before: a draw modifier sees the
            // size of the node at its own position in the chain, so placed here the tint spans
            // only the bubble-and-footer content, not the trailing gap to the next message —
            // and the gesture region matches it, rather than reaching into that dead space too.
            .selectedTint(
                isSelected || highlightAlpha > 0f,
                if (isSelected) {
                    colors.selectionTint
                } else {
                    colors.selectionTint.copy(alpha = colors.selectionTint.alpha * highlightAlpha)
                },
                mergeAbove,
                mergeBelow,
                trailingGap,
            )
            // Two distinct shapes, not one detector with a conditionally-null onTap: an inactive
            // tap must reach RichText's own link handling untouched (see the KDoc above), which
            // only holds if `onTap` is never even PRESENT in that state, not merely unused. Keyed
            // on `selectionActive` so entering/exiting selection restarts this with the right
            // shape rather than living with whichever one was there on first composition.
            .pointerInput(selectionActive) {
                if (selectionActive) {
                    detectTapGestures(
                        onTap = { currentOnTap.value?.invoke() },
                        onLongPress = { currentOnLongPress.value?.invoke() },
                    )
                } else {
                    detectTapGestures(onLongPress = { currentOnLongPress.value?.invoke() })
                }
            }
            // After the detector above, so it sees each event first and a claimed drag is consumed
            // before the long-press and tap detectors read it.
            .then(swipe.modifier),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        // Only a user's own rejected send ever gets a badge or a discard — see this
        // function's own KDoc and [SendFailedFooter]'s.
        val failed = isUser && sendState == SendState.FAILED

        // The bubble/attachment content itself, pulled into a value rather than inlined twice:
        // a FAILED row wraps this in the retry badge's Row below; every other row renders it
        // directly, with no badge to make room for.
        val content: @Composable () -> Unit = {
            // A message can be all attachment and no words (architecture §5) — an empty text
            // pill would be a blank bubble with nothing in it, so this is the one place `text`
            // is treated as possibly absent rather than always rendered.
            // A reply with no words of its own (a photo sent as an answer) still shows what it
            // answers: the quote gets a bubble to itself, ahead of the attachments.
            if (text.isBlank() && isUser && replyTo != null) {
                Column(
                    modifier = Modifier
                        .widthIn(min = BUBBLE_CARD_MIN_WIDTH, max = 300.dp)
                        .clip(messageBubbleShape(isOutbound = true))
                        .background(colors.userBubble)
                        .padding(4.dp),
                ) {
                    QuoteCard(replyTo, baseUrl, imageLoader, onClick = quoteClick, onLongPress = { currentOnLongPress.value?.invoke() })
                }
                Spacer(Modifier.height(6.dp))
            }
            if (text.isNotBlank()) {
                if (isUser) {
                    val linkPreview = rememberBubbleLinkPreview(role, text)
                    val hasCard = linkPreview != null || replyTo != null
                    val declaredCommands = LocalDeclaredCommands.current
                    val leadingCommand = remember(text, declaredCommands) { declaredLeadingCommand(text, declaredCommands) }
                    // BoxWithConstraints, not fillMaxWidth(0.92f) directly on the pill: the pill
                    // must still hug a short message's own width, only capping — not fixing — at
                    // 92% so a long one wraps before reaching the edge, same margin as Jarvis's.
                    BoxWithConstraints {
                        val bubble = Modifier
                            .widthIn(
                                // A card needs room for its thumbnail and two lines of title, so a
                                // one-word message carrying one widens to it instead of squeezing it.
                                min = if (hasCard) minOf(BUBBLE_CARD_MIN_WIDTH, maxWidth * 0.92f) else 0.dp,
                                max = maxWidth * 0.92f,
                            )
                            // A sent bubble only — always outbound, so the tail always lands bottom-end.
                            .clip(messageBubbleShape(isOutbound = true))
                            .background(colors.userBubble)
                        if (!hasCard) {
                            Box(modifier = bubble.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                RichText(
                                    text = text,
                                    localId = localId,
                                    fontSize = 16.sp,
                                    lineHeight = 23.sp,
                                    leadingCommand = leadingCommand,
                                    leadingCommandColor = colors.commandAccent,
                                )
                            }
                        } else {
                            Column(modifier = bubble.padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = 10.dp)) {
                                // The quote leads: a reply's own link is the lesser thing in the bubble.
                                if (replyTo != null) QuoteCard(replyTo, baseUrl, imageLoader, onClick = quoteClick, onLongPress = { currentOnLongPress.value?.invoke() })
                                if (replyTo != null && linkPreview != null) Spacer(Modifier.height(4.dp))
                                if (linkPreview != null) LinkPreviewCard(linkPreview.preview, linkPreview.imageLoader)
                                RichText(
                                    text = text,
                                    localId = localId,
                                    fontSize = 16.sp,
                                    lineHeight = 23.sp,
                                    leadingCommand = leadingCommand,
                                    leadingCommandColor = colors.commandAccent,
                                    modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp),
                                )
                            }
                        }
                    }
                } else {
                    RichText(
                        text = text,
                        localId = localId,
                        fontSize = 16.sp,
                        lineHeight = 25.sp,
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            // A little air. Jarvis's words have no pill to inset them, so they sat
                            // closer to the screen edge than the user's do — the pill's own 16dp of
                            // padding had quietly been doing this job on the other side.
                            .padding(horizontal = 4.dp),
                    )
                }
            }

            // A no-op when `attachments` is empty — every existing text-only message.
            AttachmentSlot(
                attachments = attachments,
                baseUrl = baseUrl,
                imageLoader = imageLoader,
                fileDownloader = fileDownloader,
                audioPlayback = audioPlayback,
                modifier = Modifier.padding(top = if (text.isNotBlank()) 6.dp else 0.dp),
                isOutbound = isUser,
                onMediaTap = onMediaTap,
            )

            // The queued bubble's own picks — see this function's own KDoc for why this and
            // AttachmentSlot above never both have something to draw.
            if (attachments.isEmpty()) {
                PendingAttachmentSlot(
                    pendingAttachments = pendingAttachments,
                    imageLoader = imageLoader,
                    audioPlayback = audioPlayback,
                    // A hard-failed send has already stopped uploading — its ring must not go on
                    // claiming otherwise underneath the "Not delivered" footer below.
                    messageFailed = failed,
                    modifier = Modifier.padding(top = if (text.isNotBlank()) 6.dp else 0.dp),
                )
            }

            // Each block draws as its own element, stacked after everything above — never bound
            // into the bubble or an attachment cell. `hasPrecedingContent` tracks whether
            // anything has already drawn in this row so far, including an earlier block, so a gap
            // opens before every element but the row's very first.
            var hasPrecedingContent = text.isNotBlank() || attachments.isNotEmpty() || pendingAttachments.isNotEmpty()
            blocks.forEach { block ->
                when (block) {
                    is ConfirmationBlock -> {
                        ConfirmationBlockCard(
                            block = block,
                            localId = localId,
                            tapState = blockTapState,
                            // A confirmation collects nothing, so it never has values to send —
                            // `null` rather than an empty object, which would claim it collects
                            // nothing *this time* instead of that the question does not arise.
                            onTap = onBlockTap?.let { tap -> { actionId -> tap(actionId, null) } },
                            modifier = Modifier.padding(top = if (hasPrecedingContent) 6.dp else 0.dp),
                        )
                        hasPrecedingContent = true
                    }
                    is FormBlock -> {
                        FormBlockCard(
                            block = block,
                            tapState = blockTapState,
                            onTap = onBlockTap,
                            modifier = Modifier.padding(top = if (hasPrecedingContent) 6.dp else 0.dp),
                        )
                        hasPrecedingContent = true
                    }
                    is UnknownBlock -> {
                        // `summary` is required on every kind (architecture §5) — the client's
                        // own type is nullable only as a lenient-decode artifact, not because
                        // absence is a real case. No fallback is branched around it: the empty
                        // string is what a state the contract forbids collapses to, not a
                        // rendered empty state anything is meant to reach.
                        Text(
                            text = block.summary.orEmpty(),
                            fontSize = 16.sp,
                            lineHeight = 25.sp,
                            modifier = Modifier
                                .padding(top = if (hasPrecedingContent) 6.dp else 0.dp)
                                .fillMaxWidth(0.92f)
                                .padding(horizontal = 4.dp),
                        )
                        UnknownBlockChip(modifier = Modifier.padding(top = 6.dp))
                        hasPrecedingContent = true
                    }
                }
            }
        }

        // Only this block slides; the time line below and the headers above stay put. The glyph
        // sits in the gap the content leaves, drawn first so the content passes over it.
        Box(modifier = Modifier.fillMaxWidth()) {
            Icon(
                painter = painterResource(R.drawable.ic_reply),
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier
                    .align(if (isUser) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 16.dp)
                    .size(24.dp)
                    .graphicsLayer {
                        val progress = swipe.progress()
                        alpha = progress
                        scaleX = 0.6f + 0.4f * progress
                        scaleY = 0.6f + 0.4f * progress
                    },
            )
            Column(
                modifier = Modifier
                    .align(if (isUser) Alignment.TopEnd else Alignment.TopStart)
                    .graphicsLayer { translationX = swipe.translationX() },
                horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            ) {
                if (failed) {
                    // The retry affordance sits on the bubble itself, not the footer below — see
                    // [FailedRetryBadge]'s own KDoc for why it is a badge beside the content rather
                    // than an overlay on top of it.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FailedRetryBadge(onRetry = onRetry)
                        Column { content() }
                    }
                } else {
                    content()
                }
            }
        }

        // A rejected send replaces the timestamp with the discard affordance — the state of
        // the row IS the failure, so there is nothing else to say about when it was sent, and
        // retrying it is the badge's job, not this footer's.
        if (failed) {
            SendFailedFooter(onDiscardRequest = onDiscardRequest)
        } else if (time != null) {
            // Under every message, both roles, no role label — the shape says who spoke.
            // For a user message the delivery mark sits beside the time; Jarvis's has none.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp, start = 7.dp, end = 7.dp),
            ) {
                // The mark goes on the bubble's inner side — leading on a right-aligned user row,
                // trailing on Jarvis's — so the time and the delivery tick stay on the edge the
                // eye scans down, and a pin never pushes them out of line with their neighbours.
                if (pinned && isUser) PinnedMark(modifier = Modifier.padding(end = 8.dp))
                if (source == "live") {
                    LiveWaveMark(
                        tint = colors.textQuaternary,
                        modifier = Modifier.padding(end = 5.dp),
                    )
                }
                Text(
                    text = time,
                    fontSize = 11.sp,
                    color = colors.textQuaternary,
                    // Tabular figures, so a column of times does not shimmer as the digits
                    // change width. `.copy` rather than a fresh TextStyle: `Text`'s style
                    // parameter REPLACES LocalTextStyle, which is where the app's font comes
                    // from, so a bare TextStyle here would silently drop it.
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
                if (isUser && sendState != null) {
                    DeliveryTick(
                        state = sendState,
                        tint = colors.textQuaternary,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                if (pinned && !isUser) PinnedMark(modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

/**
 * How far an ISOLATED selected row's tint bleeds past its edge when that edge has no
 * ALSO-selected neighbour to bridge into. Horizontally it bleeds exactly
 * [CHAT_LIST_HORIZONTAL_INSET] — the same amount the list insets every row by — so the band
 * reaches the screen edges precisely the way [bleedHorizontally] already does for the unread
 * band, rather than a second, independently-drifting literal.
 *
 * Vertically it stays small on purpose: this modifier already excludes the trailing
 * message-to-message gap (see where it sits in `MessageRow`'s own modifier chain — after that
 * gap's own padding, not before), so a few dp here just rounds the band off the text and
 * timestamp it covers. A value close to that gap's own size would eat the visible space between
 * one selected row and its unselected neighbour — a selected row with no selected neighbour must
 * always keep that space visible.
 */
private val SELECTION_TINT_BLEED_VERTICAL = 2.dp

/**
 * The selected-row band: a flat, unrounded rectangle in [tint], drawn behind whatever this
 * modifier decorates rather than clipped to it — no corner radius, at any run position.
 *
 * [mergeAbove]/[mergeBelow] are what turn a run of selected rows into one seamless band without
 * ever compounding two translucent fills into a darker seam where they meet: each gap between
 * two mutually-selected rows is owned by exactly ONE side. The EARLIER (older) row extends its
 * own bottom edge the full [gapBelow] to reach the next row's node exactly — [mergeBelow] true —
 * while the LATER (newer) row contributes NOTHING on its top edge for that same gap —
 * [mergeAbove] true collapses that bleed to zero, rather than also drawing across space the row
 * above already filled. An edge with no selected neighbour keeps the isolated
 * [SELECTION_TINT_BLEED_VERTICAL] bleed, exactly as a lone selection needs.
 */
private fun Modifier.selectedTint(
    isSelected: Boolean,
    tint: Color,
    mergeAbove: Boolean,
    mergeBelow: Boolean,
    gapBelow: Dp,
): Modifier =
    if (!isSelected) this else drawBehind {
        val bleedX = CHAT_LIST_HORIZONTAL_INSET.toPx()
        val topBleed = if (mergeAbove) 0f else SELECTION_TINT_BLEED_VERTICAL.toPx()
        val bottomBleed = if (mergeBelow) gapBelow.toPx() else SELECTION_TINT_BLEED_VERTICAL.toPx()
        drawRect(
            color = tint,
            topLeft = Offset(-bleedX, -topBleed),
            size = Size(size.width + bleedX * 2, size.height + topBleed + bottomBleed),
        )
    }

/** The pin glyph alone, in the accent — the quiet marker a pinned row carries beside its time.
 * No word on screen, so the word goes to TalkBack instead: the glyph is the only thing saying
 * this row is pinned. */
@Composable
private fun LiveWaveMark(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(12.dp)) {
        val stroke = size.width * 0.12f
        val cy = size.height / 2f
        val heights = floatArrayOf(0.30f, 0.62f, 0.90f, 0.62f, 0.30f)
        val xs = floatArrayOf(0.14f, 0.32f, 0.50f, 0.68f, 0.86f)
        for (i in heights.indices) {
            val half = size.height * heights[i] / 2f
            val x = size.width * xs[i]
            drawLine(
                color = tint,
                start = Offset(x, cy - half),
                end = Offset(x, cy + half),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun PinnedMark(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_pin),
        contentDescription = "Pinned",
        tint = MaterialTheme.colorScheme.primary,
        modifier = modifier.size(11.dp),
    )
}

/**
 * The delivery mark beside a user message's time: a clock while QUEUED, a ✓ once SENT.
 *
 * Drawn, not an icon: the clock is not in `material-icons-core`, and the extended set is an
 * APK-size trap this project refuses (see `libs.versions.toml`). Two small strokes cost
 * nothing and avoid the dependency. FAILED renders no tick — [SendFailedFooter] stands in.
 */
@Composable
private fun DeliveryTick(state: SendState, tint: Color, modifier: Modifier = Modifier) {
    // A double tick needs more width than a clock or a single tick; everything else is 11dp.
    val width = if (state == SendState.DELIVERED) 15.dp else 11.dp
    Canvas(modifier = modifier.size(width = width, height = 11.dp)) {
        val h = size.height
        val stroke = 1.3.dp.toPx()
        // A checkmark whose left tip starts at [startDp] from the canvas's left edge.
        fun tick(startDp: Float) {
            val x0 = startDp.dp.toPx()
            drawLine(tint, Offset(x0, h * 0.55f), Offset(x0 + 2.2.dp.toPx(), h * 0.78f), stroke)
            drawLine(tint, Offset(x0 + 2.2.dp.toPx(), h * 0.78f), Offset(x0 + 6.0.dp.toPx(), h * 0.24f), stroke)
        }
        when (state) {
            SendState.QUEUED -> {
                val r = h / 2f - stroke
                drawCircle(color = tint, radius = r, center = center, style = Stroke(stroke))
                // Minute hand up, hour hand to the right — reads as a clock at 11dp.
                drawLine(tint, center, Offset(center.x, center.y - r * 0.6f), stroke)
                drawLine(tint, center, Offset(center.x + r * 0.45f, center.y), stroke)
            }
            SendState.SENT -> tick(2f)
            SendState.DELIVERED -> {
                tick(0.5f)
                tick(4.5f) // the second tick, overlapped to the right — WhatsApp's ✓✓
            }
            SendState.FAILED -> Unit
        }
    }
}

/**
 * "Not delivered · Discard", under a message the hub rejected.
 *
 * **Only a hub rejection lands here.** Offline does not fail — the outbox holds a queued
 * send until there is a connection (architecture §4), so "not delivered" means the hub
 * answered and refused, not that the phone is offline.
 *
 * **This strip is where a retry-tap habit lands** — retrying itself is [FailedRetryBadge]'s job,
 * beside the bubble, not here. So a tap here raises a confirm rather than deleting outright:
 * whoever reaches for this exact spot on reflex must land on a question, not on an irreversible
 * action taken at the same spot with the same gesture.
 */
@Composable
private fun SendFailedFooter(onDiscardRequest: (() -> Unit)?) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = Modifier
            .padding(top = 6.dp, end = 4.dp)
            // The whole strip is the discard target, so it must clear 48dp even though the
            // text is 12.5sp — a tap area the finger can actually find (quality bar).
            .then(if (onDiscardRequest != null) Modifier.clickable(onClick = onDiscardRequest) else Modifier)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Not delivered",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            text = " · Discard",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textSecondary,
        )
    }
}

/**
 * The retry affordance for a rejected send — a badge beside the bubble/attachment content, not
 * a footer strip. Retrying costs nothing to get wrong (it re-sends the same request, see
 * [ChatViewModel.retry]'s own doc), unlike the discard below, so it stays a plain tap with no
 * confirm of its own.
 *
 * Docked to the SIDE of the content rather than overlaid on one of its corners: this row's
 * content can be a text pill, an attachment cell, an image grid, or a caption paired with
 * either — shapes with no corner in common — while a badge beside all of them reads the same
 * regardless of which one is rendered.
 *
 * Sized at the app's own 48dp touch floor even though the visible mark is much smaller
 * (quality bar) — the same oversized-touch-around-a-small-glyph shape `DocumentChipRow`'s own
 * remove ✕ already uses.
 */
@Composable
private fun FailedRetryBadge(onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .size(48.dp)
            .then(
                if (onRetry != null) {
                    Modifier.clickable(onClick = onRetry, role = Role.Button, onClickLabel = "Retry")
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(colors.onDestructiveSurface),
            contentAlignment = Alignment.Center,
        ) {
            RetryGlyph(tint = colors.destructiveSurface)
        }
    }
}

/**
 * The date divider: "Today", "Yesterday", "Mar 15".
 *
 * A floating pill, not a flat centred label. The surface is the screen's own background at
 * near-full opacity, so the thread reads faintly *through* the pill as it scrolls under —
 * which is the entire reason it can be pinned to the top without looking like a banner.
 * There is no backdrop blur behind it: Compose has no backdrop blur (`Modifier.blur` blurs
 * the content, not what is behind it), and importing a RenderEffect library for one pill is
 * a bad trade. Skipped deliberately.
 *
 * **It must never eat a tap.** This thing floats over the thread, and a pill that swallowed
 * a long-press on the message behind it would be a bug nobody would think to look for.
 * Nothing here is clickable, and nothing here may become clickable.
 */
@Composable
fun DayDivider(label: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        DayPill(label)
    }
}

/**
 * An empty slot of the thread: a message whose page is not loaded yet. A faint bubble-shaped block
 * in the chip colour, with no fake text lines — pages load from the local cache in milliseconds,
 * so this is rarely seen, and anything louder than a quiet shape would flash.
 *
 * The height is a typical one-line bubble, not the message's: the real height is unknown until
 * it loads, and the list absorbs the difference when it does.
 */
@Composable
fun MessagePlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .height(PLACEHOLDER_BUBBLE_HEIGHT)
                .background(LocalJarvisColors.current.chipBackground, messageBubbleShape(isOutbound = false)),
        )
    }
}

private val PLACEHOLDER_BUBBLE_HEIGHT = 44.dp

/**
 * The pill alone, with no row spacing around it.
 *
 * Split out because the PINNED copy needs exactly this and not the divider row's 12/16dp of
 * vertical air — pinned, that air would push it a third of the way down the top bar. The two
 * must stay the same component, though: the pinned pill and the one flowing in the list are
 * the *same pill*, and the hand-off between them is only invisible if they are identical.
 */
@Composable
fun DayPill(label: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Text(
        text = label,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.03.em,
        color = colors.textSecondary,
        modifier = modifier
            .clip(CircleShape)
            .background(colors.dateDividerSurface)
            .border(1.dp, colors.borderDivider, CircleShape)
            .padding(horizontal = 13.dp, vertical = 5.dp),
    )
}

/** The design's 46dp jump button, trimmed a little — the visible disc, not its touch box. */
private val JUMP_BUTTON_SIZE = 40.dp

/**
 * The jump-to-newest button: a small floating disc that returns you to the bottom of the
 * thread, carrying the live unread count as a badge. Shown while the newest message is
 * scrolled off the bottom; [ChatScreen] owns *when* (the scroll condition), *where to* (the
 * scroll it fires), and [count] (the unread-count flow).
 *
 * The disc is [JUMP_BUTTON_SIZE], smaller than the app's 48dp touch floor, so the tappable box
 * is padded out to 48dp around it — only the box grows, exactly as the top-bar menu icon does.
 * That 48dp box is clipped to a circle for its own ripple, so the badge is placed OUTSIDE it —
 * an unclipped outer box holding the clickable disc and the badge as siblings — or a
 * corner-aligned badge would be clipped away by the disc's own circle before it ever drew.
 */
@Composable
fun JumpToNewestButton(onClick: () -> Unit, count: Int = 0, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(modifier = modifier.size(48.dp)) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Jump to newest messages", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(JUMP_BUTTON_SIZE)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.borderCard, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                JumpArrowGlyph(tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (count > 0) {
            UnreadBadge(count = count, modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

/**
 * A downward arrow — a shaft with a chevron head, drawn as the design's stroke rather than a
 * Material glyph, because the full down-arrow lives only in `material-icons-extended` and that
 * whole dependency is not worth one icon. Coordinates are the design's 24-unit viewBox, scaled
 * to the canvas.
 */
@Composable
private fun JumpArrowGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(18.dp)) {
        val u = size.minDimension / 24f
        val stroke = 2.4f * u
        drawLine(
            color = tint,
            start = Offset(12f * u, 5f * u),
            end = Offset(12f * u, 19f * u),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawPath(
            path = Path().apply {
                moveTo(6f * u, 13f * u)
                lineTo(12f * u, 19f * u)
                lineTo(18f * u, 13f * u)
            },
            color = tint,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * The "UNREAD MESSAGES" band, above the first unread message (design: dates & unread). A
 * full-bleed strip in a tint of the accent, a down-chevron, and an uppercase letter-spaced
 * accent label. Carries no number of its own — the live count is the jump-FAB's badge, so there
 * is exactly one count on screen.
 *
 * It bleeds past the message list's horizontal inset to the screen edges, which the band's design
 * calls for — see [bleedHorizontally], and the constant it is coupled to.
 */
@Composable
fun UnreadDivider(modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            // A gap below the band, before the first unread message — the design sets more room
            // under the divider (18px) than over it, and the row above already supplies the top.
            .padding(bottom = 14.dp)
            .bleedHorizontally(CHAT_LIST_HORIZONTAL_INSET)
            .background(accent.copy(alpha = 0.11f))
            .padding(vertical = 8.dp, horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChevronDownGlyph(tint = accent)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "UNREAD MESSAGES",
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.06.em,
            color = accent,
        )
    }
}

/** The design's plain down-chevron (24-unit viewBox `6 9 · 12 15 · 18 9`), scaled to the canvas. */
@Composable
private fun ChevronDownGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(14.dp)) {
        val u = size.minDimension / 24f
        drawPath(
            path = Path().apply {
                moveTo(6f * u, 9f * u)
                lineTo(12f * u, 15f * u)
                lineTo(18f * u, 9f * u)
            },
            color = tint,
            style = Stroke(width = 2.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * Grow this node [inset] past each side of its parent and re-place it there, so a strip inside the
 * horizontally-inset message list still reaches the screen edges. Reports the parent's width for
 * layout, so the row above and below are unaffected — only the child draws wider.
 *
 * Coupled to `ChatScreen`'s `LazyColumn` horizontal padding via [CHAT_LIST_HORIZONTAL_INSET]:
 * bleed exactly the inset it undoes, or the band stops short of an edge or runs off it.
 */
private fun Modifier.bleedHorizontally(inset: Dp) = this.layout { measurable, constraints ->
    val extra = inset.roundToPx() * 2
    val placeable = measurable.measure(
        constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra),
    )
    layout(constraints.maxWidth, placeable.height) {
        placeable.place(-inset.roundToPx(), 0)
    }
}
