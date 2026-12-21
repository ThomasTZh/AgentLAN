package dev.agentlan.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.proto.ModelOption
import dev.agentlan.mobile.proto.ThinkingOption
import dev.agentlan.mobile.ui.chat.ChatActions
import dev.agentlan.mobile.ui.chat.ChatContent
import dev.agentlan.mobile.ui.chat.ChatFixtures
import dev.agentlan.mobile.ui.chat.MarkdownView
import dev.agentlan.mobile.ui.settings.SettingsActions
import dev.agentlan.mobile.ui.settings.SettingsContent
import dev.agentlan.mobile.ui.settings.SettingsUiState
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import dev.agentlan.mobile.ui.theme.LocalAgentLanTextScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.4 whole-app text-size device checks: the theme multiplies the platform
 * font scale for Small/Normal/Large while preserving device density, the
 * Settings radio rows apply a preset immediately and scale the live preview
 * and the rest of Settings, dialogs and controls inherit the same scale, and
 * Markdown tables, code gutters and chat rendering stay usable at Large.
 */
@RunWith(AndroidJUnit4::class)
class TextSizeUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun firstBounds(tag: String): Rect =
        rule.onAllNodesWithTag(tag)[0].fetchSemanticsNode().boundsInRoot

    private fun unmergedBounds(tag: String): Rect =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun textBounds(text: String): Rect =
        rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun unmergedTextBounds(text: String): Rect =
        rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun themeScalesMaterialTypographyForEveryPresetAndKeepsDensityUnchanged() {
        val observedFontSize = mutableMapOf<TextSizePreset, Float>()
        val observedLineHeight = mutableMapOf<TextSizePreset, Float>()
        val observedDensityFontScale = mutableMapOf<TextSizePreset, Float>()
        val observedTextScale = mutableMapOf<TextSizePreset, Float>()
        val baseBody = Typography().bodyMedium

        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2.5f, 1.4f)) {
                Column {
                    TextSizePreset.entries.forEach { preset ->
                        AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = preset) {
                            observedFontSize[preset] = MaterialTheme.typography.bodyMedium.fontSize.value
                            observedLineHeight[preset] = MaterialTheme.typography.bodyMedium.lineHeight.value
                            observedDensityFontScale[preset] = LocalDensity.current.fontScale
                            observedTextScale[preset] = LocalAgentLanTextScale.current
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            for (preset in TextSizePreset.entries) {
                assertEquals(
                    "device font scale must stay untouched at ${preset.label}",
                    1.4f,
                    observedDensityFontScale[preset]!!,
                    0.0001f,
                )
                assertEquals(
                    "body font size at ${preset.label}",
                    baseBody.fontSize.value * preset.scale,
                    observedFontSize[preset]!!,
                    0.001f,
                )
                assertEquals(
                    "body line height at ${preset.label}",
                    baseBody.lineHeight.value * preset.scale,
                    observedLineHeight[preset]!!,
                    0.001f,
                )
                assertEquals(
                    "text-adjacent symbol scale at ${preset.label}",
                    preset.scale,
                    observedTextScale[preset]!!,
                    0.0001f,
                )
            }
        }
    }

    @Test
    fun unstyledTextAlsoScalesWithThePreset() {
        val preset = mutableStateOf(TextSizePreset.SMALL)
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = preset.value) {
                Column {
                    Text("Unstyled sample", modifier = Modifier.testTag("unstyled-sample"))
                    Text(
                        "Styled sample",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("styled-sample"),
                    )
                }
            }
        }
        rule.waitForIdle()
        val smallUnstyled = bounds("unstyled-sample").height
        val smallStyled = bounds("styled-sample").height

        preset.value = TextSizePreset.LARGE
        rule.waitForIdle()
        val largeUnstyled = bounds("unstyled-sample").height
        val largeStyled = bounds("styled-sample").height
        assertTrue("styled body text must scale", largeStyled > smallStyled)
        assertTrue(
            "unstyled text must also scale (small=$smallUnstyled, large=$largeUnstyled)",
            largeUnstyled > smallUnstyled,
        )
    }

    @Test
    fun settingsTextSizeOptionsApplyImmediatelyAndTheLivePreviewScales() {
        val textSize = mutableStateOf(TextSizePreset.SMALL)
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = textSize.value) {
                SettingsContent(
                    state = SettingsUiState(textSize = textSize.value, connections = emptyList()),
                    actions = SettingsActions(onTextSizeChange = { textSize.value = it }),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("text-size-preview").performScrollTo().assertIsDisplayed()
        val smallHeading = bounds("text-size-heading").height
        val smallPreview = bounds("text-size-preview-body").height
        rule.onNodeWithTag("text-size-preview-label").assertTextEquals("Preview · Small")
        rule.onNodeWithTag("text-size-preview-body").assertTextEquals("Chat text sample")

        // Selecting Normal applies immediately: the preview label, code sample
        // and the whole Settings screen scale without leaving or reconnecting.
        rule.onNodeWithTag("text-size-normal").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(TextSizePreset.NORMAL, textSize.value)
        rule.onNodeWithTag("text-size-preview-label").assertTextEquals("Preview · Normal")
        val normalPreview = bounds("text-size-preview-body").height
        assertTrue("the live preview must grow at Normal", normalPreview > smallPreview)

        rule.onNodeWithTag("text-size-large").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(TextSizePreset.LARGE, textSize.value)
        rule.onNodeWithTag("text-size-preview-label").assertTextEquals("Preview · Large")
        rule.onNodeWithTag("text-size-preview-code").assertTextEquals("val textSize = \"Large\"")
        val largePreview = bounds("text-size-preview-body").height
        val largeHeading = bounds("text-size-heading").height
        assertTrue("the live preview must grow at Large", largePreview > normalPreview)
        assertTrue("the whole Settings screen must scale at Large", largeHeading > smallHeading)
        assertEquals("Large is 1.30x Small", TextSizePreset.LARGE.scale, largePreview / smallPreview, 0.12f)

        // The largest preset keeps the options and preview scrollable and usable.
        rule.onNodeWithTag("text-size-large").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("text-size-preview").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun dialogTextAndActionButtonsScaleWithThePresetAndStayClickable() {
        val preset = mutableStateOf(TextSizePreset.SMALL)
        val showDialog = mutableStateOf(false)
        var clicks = 0
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = preset.value) {
                Column {
                    Text(
                        "Control sample",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("control-sample"),
                    )
                    Button(
                        onClick = { clicks += 1 },
                        modifier = Modifier.testTag("action-button"),
                    ) {
                        Text("Sample action", modifier = Modifier.testTag("action-text"))
                    }
                }
                if (showDialog.value) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("Dialog title", modifier = Modifier.testTag("dialog-title")) },
                        text = { Text("Dialog body sample", modifier = Modifier.testTag("dialog-body")) },
                        confirmButton = {
                            TextButton(
                                onClick = { clicks += 1 },
                                modifier = Modifier.testTag("dialog-confirm"),
                            ) { Text("Continue") }
                        },
                    )
                }
            }
        }
        rule.waitForIdle()
        val smallControl = bounds("control-sample").height
        val smallAction = unmergedBounds("action-text").height
        rule.onNodeWithTag("action-button").performClick()
        rule.waitForIdle()
        assertEquals(1, clicks)

        showDialog.value = true
        rule.waitForIdle()
        val smallTitle = unmergedBounds("dialog-title").height
        val smallBody = unmergedBounds("dialog-body").height
        showDialog.value = false
        rule.waitForIdle()

        preset.value = TextSizePreset.LARGE
        rule.waitForIdle()
        assertTrue("body text in the screen must scale", bounds("control-sample").height > smallControl)
        assertTrue("button label must scale", unmergedBounds("action-text").height > smallAction)

        // A dialog opened at Large inherits the whole-app preset for title,
        // body and its confirm control.
        showDialog.value = true
        rule.waitForIdle()
        assertTrue(
            "dialog title text must inherit the preset (small=$smallTitle, large=${unmergedBounds("dialog-title").height})",
            unmergedBounds("dialog-title").height > smallTitle,
        )
        assertTrue(
            "dialog body text must inherit the preset (small=$smallBody, large=${unmergedBounds("dialog-body").height})",
            unmergedBounds("dialog-body").height > smallBody,
        )
        rule.onNodeWithTag("dialog-confirm").performClick()
        rule.waitForIdle()
        assertEquals(2, clicks)
    }

    @Test
    fun markdownTableColumnsAndCodeGutterScaleWithTheTextPreset() {
        val preset = mutableStateOf(TextSizePreset.SMALL)
        val markdown = """
            # Heading

            Paragraph at the selected text size.

            - first list item
            - second list item

            | First column | Second column | Third column | Fourth column |
            | --- | --- | --- | --- |
            | One | Two | Three | Four |

            ```kotlin
            val a = 1
            val b = 2
            ```
        """.trimIndent()
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = preset.value) {
                Column(Modifier.width(360.dp)) {
                    MarkdownView(text = markdown, onCopyCode = {})
                }
            }
        }
        rule.waitForIdle()
        val smallGutter = firstBounds("code-gutter").width
        val smallColumn = textBounds("First column").width
        rule.onNodeWithTag("markdown-table").assertExists()
        rule.onNodeWithText("Heading").assertExists()
        rule.onNodeWithText("first list item").assertExists()

        preset.value = TextSizePreset.LARGE
        rule.waitForIdle()
        val largeGutter = firstBounds("code-gutter").width
        val largeColumn = textBounds("First column").width
        assertTrue("the code line-number gutter must scale with the text", largeGutter > smallGutter)
        assertTrue("table columns must widen with the text", largeColumn > smallColumn)
        rule.onNodeWithTag("markdown-table").assertExists()
        val codeLines = rule.onAllNodesWithTag("code-text")
        codeLines.assertCountEquals(2)
        codeLines[0].assertTextEquals("val a = 1")
        codeLines[1].assertTextEquals("val b = 2")
        rule.onNodeWithText("Heading").assertExists()
        rule.onNodeWithText("first list item").assertExists()
        rule.onNodeWithText("One").assertExists()
    }

    @Test
    fun settingsPickerSheetTextScalesWithThePreset() {
        val preset = mutableStateOf(TextSizePreset.SMALL)
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = preset.value) {
                SettingsContent(
                    state = SettingsUiState(textSize = preset.value, connections = emptyList()),
                    actions = SettingsActions(),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-row").performScrollTo().performClick()
        rule.waitForIdle()
        val smallOption = unmergedTextBounds("Verbose").height
        rule.onNodeWithTag("work-details-option-detailed").performClick()
        rule.waitForIdle()

        preset.value = TextSizePreset.LARGE
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-row").performScrollTo().performClick()
        rule.waitForIdle()
        val largeOption = unmergedTextBounds("Verbose").height
        assertTrue(
            "picker sheet option text must scale at Large (small=$smallOption, large=$largeOption)",
            largeOption > smallOption,
        )
        rule.onNodeWithTag("work-details-option-detailed").performClick()
        rule.waitForIdle()
    }

    @Test
    fun settingsAtLargeKeepsPickerRowsTogglesAndStopReachable() {
        val connection = SavedConnection(
            id = "c1",
            name = "Desk DSH",
            host = "192.168.1.20",
            port = 3083,
            harness = "dsh",
            hostName = "Desk DSH",
            pinSaved = true,
            alertsEnabled = true,
        )
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.LARGE) {
                SettingsContent(
                    state = SettingsUiState(
                        textSize = TextSizePreset.LARGE,
                        connections = listOf(connection),
                    ),
                    actions = SettingsActions(),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-row").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("work-details-row").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("work-details-option-verbose").assertExists().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("collapse-timing-row").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("alerts-toggle-c1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("stop-agentlan").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("open-notification-settings").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun composerPickerChipsWrapAndStayInsideTheComposerAtLarge() {
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.LARGE) {
                ChatContent(
                    state = ChatFixtures.state(
                        items = listOf(ChatFixtures.user(), ChatFixtures.assistant()),
                        models = listOf(ModelOption("m1", "DeepSeek-V4.1-Flash")),
                        thinking = listOf(ThinkingOption("low", "Max")),
                    ),
                    actions = ChatActions(),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("model-chip").assertIsDisplayed()
        rule.onNodeWithTag("thinking-chip").assertIsDisplayed()
        val composer = bounds("composer")
        val model = bounds("model-chip")
        val thinking = bounds("thinking-chip")
        assertTrue("the model chip must stay inside the composer at Large", model.left >= composer.left - 0.5f && model.right <= composer.right + 0.5f)
        assertTrue(
            "the thinking chip must stay inside the composer at Large",
            thinking.left >= composer.left - 0.5f && thinking.right <= composer.right + 0.5f,
        )
    }

    @Test
    fun chatAtLargeRendersMarkdownListsCodeTableAndKeepsTheComposerUsable() {
        val markdown = """
            # Release notes

            Paragraph at the large text size.

            - first list item
            - second list item

            | Name | Value |
            | --- | --- |
            | Alpha | 1 |
            | Beta | 2 |

            ```kotlin
            val answer = 42
            ```
        """.trimIndent()
        rule.setContent {
            AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.LARGE) {
                ChatContent(
                    state = ChatFixtures.state(
                        items = listOf(
                            ChatFixtures.user(id = "u1", text = "Hello at the large preset"),
                            ChatFixtures.assistant(id = "a1", text = markdown),
                            ChatFixtures.notice(id = "n1", text = "Notice at the large preset"),
                        ),
                    ),
                    actions = ChatActions(),
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("composer").assertIsDisplayed()
        rule.onNodeWithTag("composer-input").assertIsDisplayed()
        rule.onNodeWithTag("send-button").assertIsDisplayed()

        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag("item-a1"))
        rule.waitForIdle()
        rule.onNodeWithTag("item-a1").assertExists()
        rule.onNodeWithText("Release notes").assertExists()
        rule.onNodeWithText("first list item").assertExists()
        rule.onNodeWithTag("markdown-table").assertExists()
        rule.onNodeWithTag("code-text").assertTextEquals("val answer = 42")
        rule.onNodeWithTag("copy-a1").assertExists()
        rule.onNodeWithTag("copy-a1").assertContentDescriptionEquals("Copy response")
    }
}
