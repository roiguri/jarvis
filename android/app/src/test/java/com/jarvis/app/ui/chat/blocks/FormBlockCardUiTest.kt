package com.jarvis.app.ui.chat.blocks

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.TextFormField
import com.jarvis.app.ui.theme.JarvisTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FormBlockCardUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleForm(
        state: String? = null,
        values: Map<String, JsonPrimitive>? = null,
    ) = FormBlock(
        summary = "Push day workout form",
        state = state,
        values = values,
        payload = FormPayload(
            callbackId = "form-ui-1",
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
                    fields = listOf(
                        TextFormField(fieldId = "notes", default = "solid"),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun `pending form edits field and submits updated JsonObject values`() {
        var submittedAction: String? = null
        var submittedValues: JsonObject? = null

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                FormBlockCard(
                    block = sampleForm(),
                    onTap = { actionId, values ->
                        submittedAction = actionId
                        submittedValues = values
                    },
                )
            }
        }

        composeRule.onNodeWithText("Push day").assertIsDisplayed()
        composeRule.onNodeWithText("Bench press").assertIsDisplayed()
        composeRule.onNodeWithText("8").performTextReplacement("10")
        composeRule.onNodeWithText("solid").performTextReplacement("felt strong")
        composeRule.onNodeWithText("Log workout").assertIsDisplayed().performClick()

        assertEquals("submit", submittedAction)
        assertNotNull(submittedValues)
        assertEquals(10, (submittedValues!!["reps"] as JsonPrimitive).int)
        assertEquals(60.0, (submittedValues!!["weight"] as JsonPrimitive).double, 0.001)
        assertEquals("felt strong", (submittedValues!!["notes"] as JsonPrimitive).content)
    }

    @Test
    fun `logged form displays server-recorded receipt values and hides submit button`() {
        composeRule.setContent {
            JarvisTheme(darkTheme = true, dynamicColor = false) {
                FormBlockCard(
                    block = sampleForm(
                        state = "logged",
                        values = mapOf(
                            "reps" to JsonPrimitive(12),
                            "weight" to JsonPrimitive(62.5),
                            "notes" to JsonPrimitive("new PR"),
                        ),
                    ),
                )
            }
        }

        composeRule.onNodeWithText("Push day").assertIsDisplayed()
        composeRule.onNodeWithText("new PR").assertIsDisplayed()
        composeRule.onNodeWithText("Log workout").assertDoesNotExist()
    }
}
