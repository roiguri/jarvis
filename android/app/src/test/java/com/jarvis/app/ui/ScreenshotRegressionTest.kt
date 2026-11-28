package com.jarvis.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.ui.chat.blocks.ConfirmationBlockCard
import com.jarvis.app.ui.chat.blocks.FormBlockCard
import com.jarvis.app.ui.richtext.RichText
import com.jarvis.app.ui.theme.JarvisTheme
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Curated visual regression snapshots for Jarvis's core UI components (light & dark themes).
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

    @Test
    fun richtext_markdown_light() {
        snapshot("richtext_markdown_light", darkTheme = false) {
            RichText(
                text = "### Weekly Summary\n- **Workouts:** 4 completed\n- *Next up:* `Push day` at 18:00\n\n> Consistency beats intensity.",
                localId = 6L,
            )
        }
    }
}
