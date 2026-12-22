package com.jarvis.app.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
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
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.ui.chat.blocks.BlockTapState
import com.jarvis.app.ui.chat.blocks.ConfirmationBlockCard
import com.jarvis.app.ui.chat.blocks.FormBlockCard
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.delay

private enum class LiveElementKind {
    CONFIRM,
    FORM,
    REMINDER,
    MEDIA,
}

private data class LiveElementChipItem(
    val serverId: Int,
    val message: CachedMessage,
    val kind: LiveElementKind,
    val label: String,
    val isResolved: Boolean = false,
)

/**
 * Unified interactive element dock for Live Mode.
 *
 * Observes [MessageCache.recentSyncedFlow] and surfaces compact chips for:
 * - Unresolved `ConfirmationBlock` / `FormBlock` items (plus any resolved during this session)
 * - Proactive reminders / heartbeats arriving during the session (`source` in `reminder|heartbeat|notifier`)
 * - New assistant media attachments arriving during the session
 *
 * Tapping a chip opens a [ModalBottomSheet] reusing the exact existing [ConfirmationBlockCard]
 * and [FormBlockCard] composables wired through the app-scoped [BlockActionCoordinator].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveElementDock(
    messageCache: MessageCache,
    actionCoordinator: BlockActionCoordinator,
    imageLoader: ImageLoader,
    attachmentBaseUrl: String?,
    jarvisSpeaking: Boolean,
    onPointAtCard: () -> Unit,
    onOpenInChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recentMessagesOrNull by messageCache.recentSyncedFlow(limit = 20)
        .collectAsStateWithLifecycle(initialValue = null)
    val recentMessages = recentMessagesOrNull.orEmpty()
    val tapStates by actionCoordinator.tapStates.collectAsStateWithLifecycle()
    val colors = LocalJarvisColors.current

    // Baseline serverId captured on the first Room emission (0 if empty) so historical messages
    // stay quiet while the very first message on an empty cache is never swallowed.
    var baselineServerId by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(recentMessagesOrNull) {
        val loaded = recentMessagesOrNull ?: return@LaunchedEffect
        if (baselineServerId == null) {
            baselineServerId = loaded.mapNotNull { it.serverId }.maxOrNull() ?: 0
        }
    }

    var dismissedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var seenIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var retainedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var activeItemServerId by remember { mutableStateOf<Int?>(null) }
    var unpointedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }

    val items = remember(recentMessages, baselineServerId, dismissedIds, retainedIds, tapStates) {
        val base = baselineServerId ?: Int.MAX_VALUE
        recentMessages.mapNotNull { msg ->
            val sid = msg.serverId ?: return@mapNotNull null
            if (sid in dismissedIds) return@mapNotNull null

            val confirm = msg.blocks.filterIsInstance<ConfirmationBlock>().firstOrNull()
            val form = msg.blocks.filterIsInstance<FormBlock>().firstOrNull()
            val tap = tapStates[sid]
            val isNewThisSession = sid > base
            val isRetained = sid in retainedIds

            when {
                confirm != null && (confirm.state == null || isNewThisSession || isRetained) -> LiveElementChipItem(
                    serverId = sid,
                    message = msg,
                    kind = LiveElementKind.CONFIRM,
                    label = confirm.payload.title?.takeIf { it.isNotBlank() } ?: "Confirm action",
                    isResolved = confirm.state != null || tap is BlockTapState.ResolvedElsewhere,
                )
                form != null && (form.state == null || isNewThisSession || isRetained) -> LiveElementChipItem(
                    serverId = sid,
                    message = msg,
                    kind = LiveElementKind.FORM,
                    label = form.payload.title.ifBlank { "Form" },
                    isResolved = form.state != null || tap is BlockTapState.ResolvedElsewhere,
                )
                isNewThisSession && msg.role == "assistant" && msg.source in PROACTIVE_SOURCES -> LiveElementChipItem(
                    serverId = sid,
                    message = msg,
                    kind = LiveElementKind.REMINDER,
                    label = msg.text.trim().lineSequence().firstOrNull()?.take(34) ?: "Update",
                )
                isNewThisSession && msg.role == "assistant" && msg.attachments.isNotEmpty() -> LiveElementChipItem(
                    serverId = sid,
                    message = msg,
                    kind = LiveElementKind.MEDIA,
                    label = msg.attachments.firstOrNull()?.filename ?: "Attachment",
                )
                else -> null
            }
        }
    }

    LaunchedEffect(items) {
        val fresh = items.map { it.serverId }.filter { it !in seenIds }
        if (fresh.isNotEmpty()) {
            seenIds = seenIds + fresh
            val base = baselineServerId ?: Int.MAX_VALUE
            unpointedIds = unpointedIds + items
                .filter { it.serverId in fresh && it.serverId > base }
                .filter { it.kind == LiveElementKind.CONFIRM || it.kind == LiveElementKind.FORM }
                .map { it.serverId }
        }
    }

    // Cards are often posted while the tool still runs, so the gesture waits for Jarvis's voice. One
    // that was answered, opened or dismissed in the meantime needs no pointing out.
    val pointPending = activeItemServerId == null &&
        items.any { it.serverId in unpointedIds && !it.isResolved }
    LaunchedEffect(pointPending, jarvisSpeaking) {
        if (pointPending && jarvisSpeaking) {
            delay(POINT_AFTER_SPEECH_MS)
            unpointedIds = emptySet()
            onPointAtCard()
        }
    }

    if (items.isNotEmpty()) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 4.dp),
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
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (item.isResolved) colors.successSurface else MaterialTheme.colorScheme.surface,
                        )
                        .border(
                            1.dp,
                            if (item.isResolved) colors.successBorder else colors.borderCard,
                            RoundedCornerShape(999.dp),
                        )
                        .clickable {
                            retainedIds = retainedIds + item.serverId
                            unpointedIds = unpointedIds - item.serverId
                            activeItemServerId = item.serverId
                        }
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
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable { dismissedIds = dismissedIds + item.serverId },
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
