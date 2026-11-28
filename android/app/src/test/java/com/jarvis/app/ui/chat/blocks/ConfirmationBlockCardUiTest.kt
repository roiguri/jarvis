package com.jarvis.app.ui.chat.blocks

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConfirmationBlockCardUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleBlock(
        state: String? = null,
        title: String? = null,
        confirmLabel: String? = null,
        cancelLabel: String? = null,
    ) = ConfirmationBlock(
        summary = "Delete 3 drafts?",
        state = state,
        payload = ConfirmationPayload(
            callbackId = "cb-ui-1",
            body = "Delete 3 drafts?",
            title = title,
            confirmLabel = confirmLabel,
            cancelLabel = cancelLabel,
        ),
    )

    @Test
    fun `pending confirmation renders default buttons and dispatches confirm and cancel taps`() {
        val tapped = mutableListOf<String>()

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                ConfirmationBlockCard(
                    block = sampleBlock(),
                    localId = 1L,
                    onTap = { tapped += it },
                )
            }
        }

        composeRule.onNodeWithText("Delete 3 drafts?").assertIsDisplayed()
        composeRule.onNodeWithText("Confirm").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed().performClick()

        assertEquals(listOf("confirm", "cancel"), tapped)
    }

    @Test
    fun `custom title and button labels render verbatim`() {
        val tapped = mutableListOf<String>()

        composeRule.setContent {
            JarvisTheme(darkTheme = true, dynamicColor = false) {
                ConfirmationBlockCard(
                    block = sampleBlock(
                        title = "Destructive action",
                        confirmLabel = "Delete now",
                        cancelLabel = "Keep drafts",
                    ),
                    localId = 2L,
                    onTap = { tapped += it },
                )
            }
        }

        composeRule.onNodeWithText("Destructive action").assertIsDisplayed()
        composeRule.onNodeWithText("Delete now").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Keep drafts").assertIsDisplayed()

        assertEquals(listOf("confirm"), tapped)
    }

    @Test
    fun `resolved confirmed state removes action buttons and shows settled outcome`() {
        val tapped = mutableListOf<String>()

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                ConfirmationBlockCard(
                    block = sampleBlock(state = "confirmed"),
                    localId = 3L,
                    onTap = { tapped += it },
                )
            }
        }

        composeRule.onNodeWithText("Delete 3 drafts?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertDoesNotExist()
        assertEquals(emptyList<String>(), tapped)
    }

    @Test
    fun `offline refused state keeps buttons live and shows offline strip`() {
        val tapped = mutableListOf<String>()

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                ConfirmationBlockCard(
                    block = sampleBlock(),
                    localId = 4L,
                    tapState = BlockTapState.OfflineRefused,
                    onTap = { tapped += it },
                )
            }
        }

        composeRule.onNodeWithText("Can't send while offline - nothing was queued").assertIsDisplayed()
        composeRule.onNodeWithText("Confirm").assertIsDisplayed().performClick()
        assertEquals(listOf("confirm"), tapped)
    }
}
