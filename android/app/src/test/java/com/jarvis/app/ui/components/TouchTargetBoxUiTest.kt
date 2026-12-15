package com.jarvis.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TouchTargetBoxUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `holds 48dp touch target without inflating inner control and routes clicks`() {
        var clicks = 0

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                TouchTargetBox(
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("outer"),
                ) { rippleModifier ->
                    Box(
                        modifier = Modifier
                            .testTag("inner")
                            .size(24.dp)
                            .clip(CircleShape)
                            .then(rippleModifier),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("outer")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, clicks)

        composeRule.onNodeWithTag("inner", useUnmergedTree = true)
            .assertWidthIsEqualTo(24.dp)
            .assertHeightIsEqualTo(24.dp)
    }

    @Test
    fun `disabled touch target ignores clicks`() {
        var clicks = 0

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                TouchTargetBox(
                    onClick = { clicks++ },
                    enabled = false,
                    modifier = Modifier.testTag("outer"),
                ) { rippleModifier ->
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .then(rippleModifier),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("outer").performClick()
        assertEquals(0, clicks)
    }
}
