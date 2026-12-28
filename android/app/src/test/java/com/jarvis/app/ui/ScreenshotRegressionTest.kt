package com.jarvis.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarvis.app.R
import com.jarvis.app.data.linkpreview.LinkPreview
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppRowModel
import com.jarvis.app.ui.apps.AppsList
import com.jarvis.app.ui.chat.ChatTopBar
import com.jarvis.app.ui.chat.ComposerPreview
import com.jarvis.app.ui.chat.LinkPreviewInset
import com.jarvis.app.ui.chat.PinnedBar
import com.jarvis.app.ui.chat.QuoteCard
import com.jarvis.app.ui.chat.blocks.ConfirmationBlockCard
import com.jarvis.app.ui.chat.blocks.FormBlockCard
import com.jarvis.app.ui.richtext.RichText
import com.jarvis.app.ui.shortcuts.CollectionShortcutSheetContent
import com.jarvis.app.ui.shortcuts.PreviewIconShape
import com.jarvis.app.ui.theme.JarvisTheme
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Curated visual regression snapshots for Jarvis's isolated UI components (light & dark themes).
 * Each test renders a single component in isolation so a change to one surface never forces
 * unrelated golden PNGs to be re-recorded.
 *
 * Re-record after intentional visual changes:
 *   cd android && ./gradlew recordRoborazziDebug --tests "com.jarvis.app.ui.ScreenshotRegressionTest"
 *
 * Verify against committed golden PNGs:
 *   cd android && ./gradlew verifyRoborazziDebug --tests "com.jarvis.app.ui.ScreenshotRegressionTest"
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ScreenshotRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val options = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(
            changeThreshold = 0.01f,
        ),
    )

    private fun snapshot(
        name: String,
        darkTheme: Boolean,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            JarvisTheme(darkTheme = darkTheme, dynamicColor = false) {
                Box(
                    modifier = Modifier
                        .width(380.dp)
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                ) {
                    content()
                }
            }
        }
        composeRule.onRoot().captureRoboImage(
            filePath = "src/test/snapshots/$name.png",
            roborazziOptions = options,
        )
    }

    private fun sampleConfirmation(state: String? = null) = ConfirmationBlock(
        summary = "Delete 3 draft notes?",
        state = state,
        payload = ConfirmationPayload(
            callbackId = "cb-snap-1",
            title = "Confirm deletion",
            body = "Delete **3 draft notes** from your archive? This cannot be undone.",
            confirmLabel = "Delete",
            cancelLabel = "Keep",
        ),
    )

    private fun sampleForm(
        state: String? = null,
        values: Map<String, JsonPrimitive>? = null,
    ) = FormBlock(
        summary = "Push day workout form",
        state = state,
        values = values,
        payload = FormPayload(
            callbackId = "form-snap-1",
            title = "Push day",
            subtitle = "Adjust what you hit",
            submitLabel = "Log workout",
            rows = listOf(
                FormRow(
                    label = "Bench press",
                    fields = listOf(
                        NumberFormField(fieldId = "reps", unit = "reps", default = 8.0),
                        NumberFormField(fieldId = "weight", unit = "kg", default = 60.0),
                    ),
                ),
                FormRow(
                    label = "Notes",
                    fields = listOf(TextFormField(fieldId = "notes", default = "solid")),
                ),
            ),
        ),
    )

    private fun sampleApps() = listOf(
        AppRowModel(ns = "memory", label = "Memory", icon = R.drawable.ic_app_memories),
        AppRowModel(ns = "travel", label = "Travel", icon = R.drawable.ic_app_travel),
        AppRowModel(ns = "fitness", label = "Fitness", icon = R.drawable.ic_app_fitness),
        AppRowModel(ns = "collections", label = "Collections", icon = R.drawable.ic_app_lists),
    )

    // --- Interactive blocks ---

    @Test
    fun confirmation_card_pending_light() {
        snapshot("confirmation_card_pending_light", darkTheme = false) {
            ConfirmationBlockCard(block = sampleConfirmation(), localId = 1L, onTap = {})
        }
    }

    @Test
    fun confirmation_card_pending_dark() {
        snapshot("confirmation_card_pending_dark", darkTheme = true) {
            ConfirmationBlockCard(block = sampleConfirmation(), localId = 2L, onTap = {})
        }
    }

    @Test
    fun confirmation_card_confirmed_light() {
        snapshot("confirmation_card_confirmed_light", darkTheme = false) {
            ConfirmationBlockCard(block = sampleConfirmation(state = "confirmed"), localId = 3L)
        }
    }

    @Test
    fun form_card_open_light() {
        snapshot("form_card_open_light", darkTheme = false) {
            FormBlockCard(block = sampleForm(), onTap = { _, _ -> })
        }
    }

    @Test
    fun form_card_logged_dark() {
        snapshot("form_card_logged_dark", darkTheme = true) {
            FormBlockCard(
                block = sampleForm(
                    state = "logged",
                    values = mapOf(
                        "reps" to JsonPrimitive(10),
                        "weight" to JsonPrimitive(62.5),
                        "notes" to JsonPrimitive("felt strong"),
                    ),
                ),
            )
        }
    }

    // --- Rich text / markdown ---

    @Test
    fun richtext_markdown_light() {
        snapshot("richtext_markdown_light", darkTheme = false) {
            RichText(
                text = "### Weekly Summary\n- **Workouts:** 4 completed\n- *Next up:* `Push day` at 18:00\n\n> Consistency beats intensity.",
                localId = 6L,
            )
        }
    }

    // --- Chat chrome, quotes, link preview ---

    @Test
    fun chat_top_bar_light() {
        snapshot("chat_top_bar_light", darkTheme = false) {
            ChatTopBar(onOpenDrawer = {}, onOpenSearch = {})
        }
    }

    @Test
    fun pinned_bar_light() {
        snapshot("pinned_bar_light", darkTheme = false) {
            PinnedBar(
                text = "Flight LY 091 departs Tuesday at 09:40 from Terminal 3",
                position = 1,
                total = 3,
                dimmed = false,
                onTap = {},
                onLongPress = {},
            )
        }
    }

    @Test
    fun pinned_bar_dark() {
        snapshot("pinned_bar_dark", darkTheme = true) {
            PinnedBar(
                text = "Flight LY 091 departs Tuesday at 09:40 from Terminal 3",
                position = 1,
                total = 3,
                dimmed = false,
                onTap = {},
                onLongPress = {},
            )
        }
    }

    @Test
    fun quote_card_light() {
        snapshot("quote_card_light", darkTheme = false) {
            val loader = ImageLoader(LocalContext.current)
            QuoteCard(
                quote = ReplyQuote(
                    id = 42,
                    role = "assistant",
                    excerpt = "Booked your 18:00 strength class and added a 30m reminder.",
                ),
                baseUrl = null,
                imageLoader = loader,
            )
        }
    }

    @Test
    fun quote_card_dark() {
        snapshot("quote_card_dark", darkTheme = true) {
            val loader = ImageLoader(LocalContext.current)
            QuoteCard(
                quote = ReplyQuote(
                    id = 42,
                    role = "assistant",
                    excerpt = "Booked your 18:00 strength class and added a 30m reminder.",
                ),
                baseUrl = null,
                imageLoader = loader,
            )
        }
    }

    @Test
    fun link_preview_inset_light() {
        snapshot("link_preview_inset_light", darkTheme = false) {
            val loader = ImageLoader(LocalContext.current)
            LinkPreviewInset(
                preview = ComposerPreview.Ready(
                    url = "https://example.com/tokyo-guide",
                    preview = LinkPreview(
                        url = "https://example.com/tokyo-guide",
                        title = "Tokyo 7-Day Itinerary & Neighborhood Guide",
                        site = "example.com",
                        imageUrl = null,
                        fetchedAtMs = 0L,
                    ),
                ),
                imageLoader = loader,
                onDismiss = {},
            )
        }
    }

    // --- Mini-apps chrome ---

    @Test
    fun apps_list_light() {
        snapshot("apps_list_light", darkTheme = false) {
            AppsList(
                rows = sampleApps(),
                scrollState = rememberScrollState(),
                onOpen = {},
                onMove = { _, _ -> },
            )
        }
    }

    @Test
    fun apps_list_dark() {
        snapshot("apps_list_dark", darkTheme = true) {
            AppsList(
                rows = sampleApps(),
                scrollState = rememberScrollState(),
                onOpen = {},
                onMove = { _, _ -> },
            )
        }
    }

    @Test
    fun app_header_unread_light() {
        snapshot("app_header_unread_light", darkTheme = false) {
            AppHeader(
                icon = R.drawable.ic_app_memories,
                name = "Memory",
                subtitle = "Everything Jarvis remembers",
                onBack = {},
                unreadCount = 3,
            )
        }
    }

    // --- Collection shortcut customizer (4 launcher icon shapes + 24 glyphs) ---

    @Test
    fun collection_shortcut_sheet_circle_light() {
        snapshot("collection_shortcut_sheet_circle_light", darkTheme = false) {
            CollectionShortcutSheetContent(
                displayLabel = "Groceries",
                selectedSwatchIndex = 0,
                selectedGlyphIndex = 1,
                previewShape = PreviewIconShape.Circle,
                onSelectSwatch = {},
                onSelectGlyph = {},
                onSelectPreviewShape = {},
                onPinClick = {},
            )
        }
    }

    @Test
    fun collection_shortcut_sheet_squircle_light() {
        snapshot("collection_shortcut_sheet_squircle_light", darkTheme = false) {
            CollectionShortcutSheetContent(
                displayLabel = "Recipes",
                selectedSwatchIndex = 1,
                selectedGlyphIndex = 10,
                previewShape = PreviewIconShape.Squircle,
                onSelectSwatch = {},
                onSelectGlyph = {},
                onSelectPreviewShape = {},
                onPinClick = {},
            )
        }
    }

    @Test
    fun collection_shortcut_sheet_rounded_light() {
        snapshot("collection_shortcut_sheet_rounded_light", darkTheme = false) {
            CollectionShortcutSheetContent(
                displayLabel = "Watchlist",
                selectedSwatchIndex = 4,
                selectedGlyphIndex = 13,
                previewShape = PreviewIconShape.Rounded,
                onSelectSwatch = {},
                onSelectGlyph = {},
                onSelectPreviewShape = {},
                onPinClick = {},
            )
        }
    }

    @Test
    fun collection_shortcut_sheet_teardrop_dark() {
        snapshot("collection_shortcut_sheet_teardrop_dark", darkTheme = true) {
            CollectionShortcutSheetContent(
                displayLabel = "Home DIY",
                selectedSwatchIndex = 2,
                selectedGlyphIndex = 15,
                previewShape = PreviewIconShape.Teardrop,
                onSelectSwatch = {},
                onSelectGlyph = {},
                onSelectPreviewShape = {},
                onPinClick = {},
            )
        }
    }
}
