package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.proto.ActiveRun
import dev.agentlan.mobile.ui.UiFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Compose coverage for the v1.6.1 running composer button and long-press menu. */
@RunWith(AndroidJUnit4::class)
class ComposerMenuUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun longPress(tag: String) {
        rule.onNodeWithTag(tag).performTouchInput { longClick() }
        rule.waitForIdle()
    }

    @Test
    fun runningWithDraftLongPressOpensQueueSteerStopInOrderAndTapInvokesExactActions() {
        var sends = 0
        var stops = 0
        val followUps = mutableListOf<FollowUpMode>()
        val holder = mutableStateOf(
            ChatFixtures.state(
                composer = ComposerState(text = "hello"),
                activeRun = ActiveRun("r1", 1),
            ),
        )
        rule.setContent {
            ChatContent(
                state = holder.value,
                actions = ChatActions(
                    onSend = { sends += 1 },
                    onStop = { stops += 1 },
                    onFollowUp = { followUps.add(it) },
                ),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("stop-button").assertDoesNotExist()
        rule.onNodeWithTag("send-button")
            .assertIsEnabled()
            .assertContentDescriptionEquals("Send, queue for after the current reply")

        longPress("send-button")
        rule.onNodeWithTag("composer-action-menu").assertExists()
        rule.onNodeWithTag("composer-menu-queue").assertExists().assertTextEquals("Queue")
        rule.onNodeWithTag("composer-menu-steer").assertExists().assertTextEquals("Steer")
        rule.onNodeWithTag("composer-menu-stop").assertExists().assertTextEquals("Stop")
        val queueTop = rule.onNodeWithTag("composer-menu-queue").fetchSemanticsNode().boundsInRoot.top
        val steerTop = rule.onNodeWithTag("composer-menu-steer").fetchSemanticsNode().boundsInRoot.top
        val stopTop = rule.onNodeWithTag("composer-menu-stop").fetchSemanticsNode().boundsInRoot.top
        assertTrue("menu order must be Queue, Steer, Stop", queueTop < steerTop && steerTop < stopTop)
        assertEquals("Queue. Send after the current reply.", descriptionOf("composer-menu-queue"))
        assertEquals("Steer. Redirect the running reply now.", descriptionOf("composer-menu-steer"))
        assertEquals("Stop. Stop the running reply.", descriptionOf("composer-menu-stop"))

        rule.onNodeWithTag("composer-menu-queue").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("composer-action-menu").assertDoesNotExist()
        assertEquals(listOf(FollowUpMode.QUEUE), followUps)
        assertEquals(0, sends)
        assertEquals(0, stops)

        longPress("send-button")
        rule.onNodeWithTag("composer-menu-steer").performClick()
        rule.waitForIdle()
        assertEquals(listOf(FollowUpMode.QUEUE, FollowUpMode.STEER), followUps)

        longPress("send-button")
        rule.onNodeWithTag("composer-menu-stop").performClick()
        rule.waitForIdle()
        assertEquals(1, stops)
        assertEquals(0, sends)
    }

    @Test
    fun runningEmptyDraftShowsStopAndItsLongPressMenuDisablesQueueAndSteer() {
        var stops = 0
        val followUps = mutableListOf<FollowUpMode>()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    composer = ComposerState(text = ""),
                    activeRun = ActiveRun("r1", 1),
                ),
                actions = ChatActions(
                    onStop = { stops += 1 },
                    onFollowUp = { followUps.add(it) },
                ),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertDoesNotExist()
        rule.onNodeWithTag("stop-button").assertIsEnabled().assertContentDescriptionEquals("Stop response")

        longPress("stop-button")
        rule.onNodeWithTag("composer-menu-queue").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("composer-menu-steer").assertExists().assertIsNotEnabled()
        rule.onNodeWithTag("composer-menu-stop").assertExists().assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, stops)
        assertTrue(followUps.isEmpty())
    }

    @Test
    fun blockedDisabledSendStillOpensTheMenuForStop() {
        var stops = 0
        var sends = 0
        val followUps = mutableListOf<FollowUpMode>()
        val holder = mutableStateOf(
            ChatFixtures.state(
                composer = ComposerState(text = "hello", sending = true),
                activeRun = ActiveRun("r1", 1),
            ),
        )
        rule.setContent {
            ChatContent(
                state = holder.value,
                actions = ChatActions(
                    onSend = { sends += 1 },
                    onStop = { stops += 1 },
                    onFollowUp = { followUps.add(it) },
                ),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertExists().assertIsNotEnabled()
            .assertContentDescriptionEquals("Send, queue for after the current reply")

        longPress("send-button")
        rule.onNodeWithTag("composer-menu-queue").assertIsNotEnabled()
        rule.onNodeWithTag("composer-menu-steer").assertIsNotEnabled()
        rule.onNodeWithTag("composer-menu-stop").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, stops)
        assertEquals(0, sends)
        assertTrue(followUps.isEmpty())

        // While stopping every row is disabled; the menu still opens on long-press.
        holder.value = holder.value.copy(
            composer = ComposerState(text = "hello"),
            stopping = true,
        )
        rule.waitForIdle()
        longPress("send-button")
        rule.onNodeWithTag("composer-menu-queue").assertIsNotEnabled()
        rule.onNodeWithTag("composer-menu-steer").assertIsNotEnabled()
        rule.onNodeWithTag("composer-menu-stop").assertIsNotEnabled()
    }

    @Test
    fun unsupportedModesAreHiddenAndLegacyHostsHaveNoMenuOrLongPress() {
        val followUps = mutableListOf<FollowUpMode>()
        val queueOnly = mutableStateOf(
            ChatFixtures.state(
                capabilities = UiFixtures.full.copy(steer = false),
                composer = ComposerState(text = "hello"),
                activeRun = ActiveRun("r1", 1),
            ),
        )
        rule.setContent {
            ChatContent(
                state = queueOnly.value,
                actions = ChatActions(onFollowUp = { followUps.add(it) }),
            )
        }
        rule.waitForIdle()
        longPress("send-button")
        rule.onNodeWithTag("composer-menu-queue").assertExists()
        rule.onNodeWithTag("composer-menu-steer").assertDoesNotExist()
        rule.onNodeWithTag("composer-menu-stop").assertExists()
        // Outside-tap/Back dismissal of the Material3 popup is verified through
        // the system input path (manual/device QA): Compose's main-window
        // performTouchInput bypasses WindowManager and cannot deliver the
        // outside event to the separate popup window.

        // Legacy host: Stop replaces Send and long-press does nothing.
        queueOnly.value = ChatFixtures.state(
            capabilities = UiFixtures.full.copy(queue = false, steer = false),
            composer = ComposerState(text = "hello"),
            activeRun = ActiveRun("r1", 1),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button").assertDoesNotExist()
        longPress("stop-button")
        rule.onNodeWithTag("composer-action-menu").assertDoesNotExist()
        assertTrue(followUps.isEmpty())
    }

    @Test
    fun idleLongPressDoesNothingAndDoesNotInvokePrimary() {
        var sends = 0
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(composer = ComposerState(text = "hello")),
                actions = ChatActions(onSend = { sends += 1 }),
            )
        }
        rule.waitForIdle()
        longPress("send-button")
        rule.onNodeWithTag("composer-action-menu").assertDoesNotExist()
        assertEquals(0, sends)
    }

    @Test
    fun steerModeAndFallbackDescriptionsMatchTheEffectiveMode() {
        val holder = mutableStateOf(
            ChatFixtures.state(
                composer = ComposerState(text = "hello"),
                activeRun = ActiveRun("r1", 1),
                followUpMode = FollowUpMode.STEER,
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("send-button")
            .assertContentDescriptionEquals("Send, steer the running reply")

        // Queue-only host with the saved Steer preference falls back to Queue
        // for the action while the preference stays Steer.
        holder.value = holder.value.copy(
            capabilities = UiFixtures.full.copy(steer = false),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("send-button")
            .assertContentDescriptionEquals("Send, queue for after the current reply")
        assertEquals(FollowUpMode.STEER, holder.value.followUpMode)
    }

    @Test
    fun accessibilityExposesLongClickAndEnabledCustomActions() {
        val followUps = mutableListOf<FollowUpMode>()
        var stops = 0
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    composer = ComposerState(text = "hello"),
                    activeRun = ActiveRun("r1", 1),
                ),
                actions = ChatActions(onFollowUp = { followUps.add(it) }, onStop = { stops += 1 }),
            )
        }
        rule.waitForIdle()
        val node = rule.onNodeWithTag("send-button").fetchSemanticsNode()
        val config = node.config
        assertEquals(Role.Button, config.getOrNull(SemanticsProperties.Role))
        assertEquals(
            listOf("Send, queue for after the current reply"),
            config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val longClick = config.getOrNull(SemanticsActions.OnLongClick)
        assertNotNull(longClick)
        assertEquals("Send options", longClick!!.label)
        val actions = config.getOrNull(SemanticsActions.CustomActions)
        assertNotNull(actions)
        assertEquals(listOf("Queue", "Steer", "Stop"), actions!!.map { it.label })
        assertTrue(actions[0].action())
        assertTrue(actions[1].action())
        assertTrue(actions[2].action())
        assertEquals(listOf(FollowUpMode.QUEUE, FollowUpMode.STEER), followUps)
        assertEquals(1, stops)
    }

    @Test
    fun disabledQueueAndSteerCustomActionsAreNoOps() {
        val followUps = mutableListOf<FollowUpMode>()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    composer = ComposerState(text = ""),
                    activeRun = ActiveRun("r1", 1),
                ),
                actions = ChatActions(onFollowUp = { followUps.add(it) }),
            )
        }
        rule.waitForIdle()
        val config = rule.onNodeWithTag("stop-button").fetchSemanticsNode().config
        val actions = config.getOrNull(SemanticsActions.CustomActions)!!
        assertEquals(listOf("Queue", "Steer", "Stop"), actions.map { it.label })
        assertFalse(actions[0].action())
        assertFalse(actions[1].action())
        assertTrue(followUps.isEmpty())
    }

    private fun descriptionOf(tag: String): String =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)!!
            .joinToString(" ")
}
