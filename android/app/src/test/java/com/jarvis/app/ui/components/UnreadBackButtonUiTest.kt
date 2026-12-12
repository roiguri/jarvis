package com.jarvis.app.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.jarvis.app.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnreadBackButtonUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `back button hides badge at zero, shows live count, caps at 99+, and invokes onBack`() {
        var unread by mutableIntStateOf(0)
        var backClicks = 0

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                UnreadBackButton(
                    onBack = { backClicks++ },
                    unreadCount = unread,
                )
            }
        }

        composeRule.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        assertEquals(1, backClicks)
        composeRule.onNodeWithText("0").assertDoesNotExist()

        unread = 3
        composeRule.waitForIdle()
        composeRule.onNodeWithText("3").assertIsDisplayed()

        unread = 120
        composeRule.waitForIdle()
        composeRule.onNodeWithText("99+").assertIsDisplayed()

        unread = 0
        composeRule.waitForIdle()
        composeRule.onNodeWithText("99+").assertDoesNotExist()
    }
}
