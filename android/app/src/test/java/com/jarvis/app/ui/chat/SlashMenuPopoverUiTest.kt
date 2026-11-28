package com.jarvis.app.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SlashMenuPopoverUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `renders matching commands and invokes onSelect when a row is tapped`() {
        val commands = listOf(
            CommandDto(name = "help", description = "Show available commands"),
            CommandDto(name = "clear", description = "Start a fresh conversation"),
        )
        var selected: CommandDto? = null
        var entered = false

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                SlashMenuPopover(
                    matches = commands,
                    anchorWidthPx = 800,
                    onSelect = { selected = it },
                    onDismissRequest = {},
                    hasEnteredOnce = true,
                    onEntered = { entered = true },
                )
            }
        }

        composeRule.onNodeWithText("/help").assertIsDisplayed()
        composeRule.onNodeWithText("Show available commands").assertIsDisplayed()
        composeRule.onNodeWithText("/clear").assertIsDisplayed().performClick()

        assertTrue(entered)
        assertEquals(commands[1], selected)
    }
}
