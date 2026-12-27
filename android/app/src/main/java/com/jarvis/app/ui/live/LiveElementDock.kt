package com.jarvis.app.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.data.actions.BlockActionCoordinator
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.live.LiveCallCards
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.ui.chat.blocks.BlockTapState
import com.jarvis.app.ui.chat.blocks.ConfirmationBlockCard
import com.jarvis.app.ui.chat.blocks.FormBlockCard
import com.jarvis.app.ui.components.TouchTargetBox
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.delay

internal enum class LiveElementKind {
    CONFIRM,
    FORM,
    REMINDER,
    MEDIA,
}

/** Shared visual pill height across both [LiveElementDock] cards and the Live photo pill. */
internal val LIVE_DOCK_PILL_HEIGHT = 40.dp

internal data class LiveElementChipItem(
    val serverId: Int,
    val message: CachedMessage,
    val kind: LiveElementKind,
    val label: String,
    val isResolved: Boolean = false,
) {
    val needsAnswer: Boolean
        get() = !isResolved && (kind == LiveElementKind.CONFIRM || kind == LiveElementKind.FORM)
}

/** The chips for this call. A card from before it stays answerable in the chat thread. */
internal fun liveElementItems(
    messages: List<CachedMessage>,
    cards: LiveCallCards,
    tapStates: Map<Int, BlockTapState>,
): List<LiveElementChipItem> = messages.mapNotNull { msg ->
    val sid = msg.serverId ?: return@mapNotNull null
    if (sid in cards.closedIds || !cards.belongsToCall(msg)) return@mapNotNull null

    val confirm = msg.blocks.filterIsInstance<ConfirmationBlock>().firstOrNull()
    val form = msg.blocks.filterIsInstance<FormBlock>().firstOrNull()
    val tap = tapStates[sid]

    when {
        confirm != null -> LiveElementChipItem(
            serverId = sid,
            message = msg,
            kind = LiveElementKind.CONFIRM,
            label = confirm.payload.title?.takeIf { it.isNotBlank() } ?: "Confirm action",
            isResolved = confirm.state != null || tap is BlockTapState.ResolvedElsewhere,
        )
        form != null -> LiveElementChipItem(
            serverId = sid,
            message = msg,
            kind = LiveElementKind.FORM,
            label = form.payload.title.ifBlank { "Form" },
            isResolved = form.state != null || tap is BlockTapState.ResolvedElsewhere,
        )
        msg.role == "assistant" && msg.source in PROACTIVE_SOURCES -> LiveElementChipItem(
            serverId = sid,
            message = msg,
            kind = LiveElementKind.REMINDER,
            label = msg.text.trim().lineSequence().firstOrNull()?.take(34) ?: "Update",
        )
        msg.role == "assistant" && msg.attachments.isNotEmpty() -> LiveElementChipItem(
            serverId = sid,
            message = msg,
            kind = LiveElementKind.MEDIA,
            label = msg.attachments.firstOrNull()?.filename ?: "Attachment",
        )
        else -> null
    }
}

/**
 * Unified interactive element dock for Live Mode.
 *
 * Observes [MessageCache.recentSyncedFlow] and surfaces compact chips for:
 * - `ConfirmationBlock` / `FormBlock` items sent during the call, answered or not
 * - Proactive reminders / heartbeats arriving during the call (`source` in `reminder|heartbeat|notifier`)
 * - New assistant media attachments arriving during the call
 *
 * Tapping a chip opens a [ModalBottomSheet] reusing the exact existing [ConfirmationBlockCard]
 * and [FormBlockCard] composables wired through the app-scoped [BlockActionCoordinator].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveElementDock(
    messageCache: MessageCache,
    cards: LiveCallCards,
    actionCoordinator: BlockActionCoordinator,
    imageLoader: ImageLoader,
    attachmentBaseUrl: String?,
    jarvisSpeaking: Boolean,
    onPointAtCard: () -> Unit,
    onCloseCard: (Int) -> Unit,
    onCardsPointed: (Set<Int>) -> Unit,
    onOpenInChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recentMessages by messageCache.recentSyncedFlow(limit = 20)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val tapStates by actionCoordinator.tapStates.collectAsStateWithLifecycle()
    val colors = LocalJarvisColors.current

    var activeItemServerId by remember { mutableStateOf<Int?>(null) }

    val items = remember(recentMessages, cards, tapStates) {
        liveElementItems(recentMessages, cards, tapStates)
    }

    // Cards are often posted while the tool still runs, so the gesture waits for Jarvis's voice. One
    // that was answered, opened or dismissed in the meantime needs no pointing out.
    val awaitingPoint = items.filter { it.needsAnswer && it.serverId !in cards.pointedIds }
        .mapTo(mutableSetOf()) { it.serverId }
    val pointPending = activeItemServerId == null && awaitingPoint.isNotEmpty()
    val currentAwaitingPoint by rememberUpdatedState(awaitingPoint)
    LaunchedEffect(pointPending, jarvisSpeaking) {
        if (pointPending && jarvisSpeaking) {
            delay(POINT_AFTER_SPEECH_MS)
            onCardsPointed(currentAwaitingPoint)
            onPointAtCard()
        }
    }

    if (items.isNotEmpty()) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val dotColor = when {
                    item.isResolved -> colors.success
                    item.kind == LiveElementKind.CONFIRM -> colors.warning
                    item.kind == LiveElementKind.FORM -> MaterialTheme.colorScheme.primary
                    item.kind == LiveElementKind.REMINDER -> colors.success
                    else -> MaterialTheme.colorScheme.primary
                }
                val pillBg = if (item.isResolved) colors.successSurface else MaterialTheme.colorScheme.surface
                val pillBorder = if (item.isResolved) colors.successBorder else colors.borderCard
                Row(
                    modifier = Modifier
                        .height(48.dp)
                        .drawBehind {
                            val pillH = LIVE_DOCK_PILL_HEIGHT.toPx()
                            val top = (size.height - pillH) / 2f
                            val strokeW = 1.dp.toPx()
                            val radius = CornerRadius(pillH / 2f, pillH / 2f)
                            drawRoundRect(
                                color = pillBg,
                                topLeft = Offset(0f, top),
                                size = Size(size.width, pillH),
                                cornerRadius = radius,
                            )
                            drawRoundRect(
                                color = pillBorder,
                                topLeft = Offset(strokeW / 2f, top + strokeW / 2f),
                                size = Size(size.width - strokeW, pillH - strokeW),
                                cornerRadius = radius,
                                style = Stroke(width = strokeW),
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TouchTargetBox(
                        onClick = {
                            onCardsPointed(setOf(item.serverId))
                            activeItemServerId = item.serverId
                        },
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                    ) { rippleModifier ->
                        Row(
                            modifier = Modifier
                                .height(LIVE_DOCK_PILL_HEIGHT)
                                .clip(RoundedCornerShape(topStart = 999.dp, bottomStart = 999.dp))
                                .then(rippleModifier)
                                .padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            if (item.isResolved) {
                                Text(
                                    text = "✓",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.success,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor),
                                )
                            }
                            Text(
                                text = item.label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (item.isResolved) colors.onSuccessSurface else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                                modifier = Modifier.widthIn(max = 180.dp),
                            )
                        }
                    }
                    TouchTargetBox(
                        onClick = { onCloseCard(item.serverId) },
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                        modifier = Modifier.semantics { contentDescription = "Close ${item.label}" },
                    ) { rippleModifier ->
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .then(rippleModifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "×",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textTertiary,
                            )
                        }
                    }
                }
            }
        }
    }

    val selected = items.firstOrNull { it.serverId == activeItemServerId }
    if (selected != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activeItemServerId = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val msg = selected.message
                val confirm = msg.blocks.filterIsInstance<ConfirmationBlock>().firstOrNull()
                val form = msg.blocks.filterIsInstance<FormBlock>().firstOrNull()
                when {
                    confirm != null -> {
                        ConfirmationBlockCard(
                            block = confirm,
                            localId = msg.localId,
                            tapState = tapStates[selected.serverId],
                            onTap = { actionId -> actionCoordinator.tap(selected.serverId, actionId) },
                        )
                    }
                    form != null -> {
                        FormBlockCard(
                            block = form,
                            tapState = tapStates[selected.serverId],
                            onTap = { actionId, values ->
                                actionCoordinator.tap(selected.serverId, actionId, values)
                            },
                        )
                    }
                    else -> {
                        val firstImg = msg.attachments.firstOrNull { it.kind == "image" }
                        if (firstImg != null && !attachmentBaseUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = "${attachmentBaseUrl.trimEnd('/')}/v1/attachments/${firstImg.id}",
                                contentDescription = firstImg.filename ?: "Attachment",
                                imageLoader = imageLoader,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp)
                                    .clip(RoundedCornerShape(14.dp)),
                            )
                        }
                        if (msg.text.isNotBlank()) {
                            Text(
                                text = msg.text.trim(),
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clickable {
                                        activeItemServerId = null
                                        onOpenInChat()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = "View in Chat",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** Lets the hand come down from the chin and the first words land before the card is shown. */
private const val POINT_AFTER_SPEECH_MS = 600L

private val PROACTIVE_SOURCES = setOf("heartbeat", "reminder", "notifier")
