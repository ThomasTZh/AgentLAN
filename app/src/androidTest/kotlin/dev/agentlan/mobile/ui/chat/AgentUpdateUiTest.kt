package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.AgentUpdate
import dev.agentlan.mobile.proto.TranscriptItem
import dev.agentlan.mobile.ui.UiFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for collapsed inline subagent and Agent Teams update rows:
 * collapsed title/label/summary/status, inline expansion of text plus
 * members/tasks, history/live ordering, Work details coexistence and the
 * plain-notice fallback on unsupported hosts.
 */
@RunWith(AndroidJUnit4::class)
class AgentUpdateUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun description(tag: String): String? =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()

    private fun stateDescription(tag: String): String? =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun role(tag: String): Role? =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role)

    private fun top(tag: String): Float = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun collapsedRowShowsTitleLabelSummaryAndStatusThenExpandsInline() {
        val update = AgentUpdate(
            family = "agentTeam",
            type = "memberMessage",
            title = "Agent Teams message",
            label = "Alice",
            summary = "Plan approved",
            status = "running",
            statusLabel = "In progress",
            actor = AgentUpdate.Actor(name = "Alice", sessionId = "child_1"),
            team = AgentUpdate.Team(id = "team_1", name = "Review Team"),
            groupId = "team:team_1",
        )
        val copied = mutableListOf<TranscriptItem>()
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user("u1", createdAt = 10),
                        ChatFixtures.agentUpdate(
                            id = "update_1",
                            text = "Full member report body\nSecond line",
                            update = update,
                            createdAt = 15,
                        ),
                        ChatFixtures.assistant("a1", createdAt = 20),
                    ),
                ),
                actions = ChatActions(onCopyMessage = { copied.add(it) }),
            )
        }
        rule.waitForIdle()

        val toggle = rule.onNodeWithTag("agent-update-toggle-update_1")
        toggle.assertExists().assertIsDisplayed()
        rule.onNodeWithTag("agent-update-title-update_1").assertTextEquals("Agent Teams message")
        rule.onNodeWithTag("agent-update-summary-update_1").assertTextEquals("Alice · Plan approved")
        rule.onNodeWithTag("agent-update-status-update_1").assertTextEquals("In progress")
        assertEquals("collapsed", stateDescription("agent-update-toggle-update_1"))
        assertEquals(Role.Button, role("agent-update-toggle-update_1"))
        assertEquals(
            "Agent update, Agent Teams message, Alice, In progress, collapsed",
            description("agent-update-toggle-update_1"),
        )
        // Collapsed rows compose no body and expose no content actions.
        rule.onNodeWithTag("agent-update-body-update_1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-text-update_1").assertDoesNotExist()
        rule.onNodeWithTag("copy-update_1").assertDoesNotExist()

        // Tap the row: details expand inline, the Copy notice action appears.
        toggle.performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("agent-update-body-update_1").assertExists()
        rule.onNodeWithTag("agent-update-text-update_1").assertExists()
        rule.onNodeWithText("Full member report body", substring = true).assertExists()
        assertEquals("expanded", stateDescription("agent-update-toggle-update_1"))
        assertEquals("Agent update, Agent Teams message, Alice, In progress", description("agent-update-toggle-update_1"))
        rule.onNodeWithTag("copy-update_1").assertExists().assertContentDescriptionEquals("Copy notice").performClick()
        assertEquals(listOf("update_1"), copied.map { it.id })

        // Tap again: everything collapses and the action disappears.
        toggle.performClick()
        rule.waitForIdle()
        assertEquals("collapsed", stateDescription("agent-update-toggle-update_1"))
        rule.onNodeWithTag("agent-update-body-update_1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-text-update_1").assertDoesNotExist()
        rule.onNodeWithTag("copy-update_1").assertDoesNotExist()
    }

    @Test
    fun teamCreatedExpandsMembersAndPlanTasksInline() {
        val update = AgentUpdate(
            family = "agentTeam",
            type = "teamCreated",
            title = "Agent team created",
            label = "Review Team",
            summary = "Review the UI",
            status = "pending",
            statusLabel = "Staged",
            team = AgentUpdate.Team(id = "team_1", name = "Review Team"),
            members = listOf(
                AgentUpdate.Member(id = "m1", name = "Alice", role = "reviewer", status = "in_progress"),
                AgentUpdate.Member(name = "Bob", role = "writer", status = "pending"),
            ),
            tasks = listOf(
                AgentUpdate.TaskItem(id = "task_1", subject = "Review patch", assignee = "Alice", status = "claimed"),
                AgentUpdate.TaskItem(id = "task_2", subject = "Write notes", assignee = "Bob", status = "pending"),
            ),
            turn = 1,
            groupId = "team:team_1",
            order = 5L,
            startedAt = 1_800_000_000_000L,
        )
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user("u1", createdAt = 10),
                        ChatFixtures.agentUpdate(
                            id = "update_2",
                            text = "Team created\n2 members, 2 tasks",
                            update = update,
                            createdAt = 15,
                        ),
                        ChatFixtures.assistant("a1", createdAt = 20),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("agent-update-title-update_2").assertTextEquals("Agent team created")
        rule.onNodeWithTag("agent-update-summary-update_2").assertTextEquals("Review Team · Review the UI")
        rule.onNodeWithTag("agent-update-status-update_2").assertTextEquals("Staged")
        rule.onNodeWithText("Alice · reviewer · In progress").assertDoesNotExist()
        rule.onNodeWithText("Members").assertDoesNotExist()
        rule.onNodeWithText("Tasks").assertDoesNotExist()

        rule.onNodeWithTag("agent-update-toggle-update_2").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("agent-update-text-update_2").assertExists()
        rule.onNodeWithTag("agent-update-members-update_2").assertTextEquals("Members")
        rule.onNodeWithTag("agent-update-member-update_2-0").assertTextEquals("Alice · reviewer · In progress")
        rule.onNodeWithTag("agent-update-member-update_2-1").assertTextEquals("Bob · writer · Pending")
        rule.onNodeWithTag("agent-update-tasks-update_2").assertTextEquals("Tasks")
        rule.onNodeWithTag("agent-update-task-update_2-0").assertTextEquals("Review patch · Alice · Claimed")
        rule.onNodeWithTag("agent-update-task-update_2-1").assertTextEquals("Write notes · Bob · Pending")
        rule.onNodeWithTag("copy-update_2").assertExists().assertContentDescriptionEquals("Copy notice")
    }

    @Test
    fun subagentSettledUsesHostTitleAndReadableFailedStatusWithTextSummaryFallback() {
        val update = AgentUpdate(
            family = "subagent",
            type = "subagentSettled",
            title = "Subtask status updated",
            label = "worker-1",
            summary = null,
            status = "failed",
            statusLabel = null,
            actor = AgentUpdate.Actor(name = "worker-1", sessionId = "child_9"),
            groupId = "subagent:child_9",
        )
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user("u1", createdAt = 10),
                        ChatFixtures.agentUpdate(
                            id = "update_3",
                            text = "Subtask failed\nClosing message: provider error",
                            update = update,
                            createdAt = 15,
                        ),
                        ChatFixtures.assistant("a1", createdAt = 20),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("agent-update-title-update_3").assertTextEquals("Subtask status updated")
        rule.onNodeWithTag("agent-update-summary-update_3").assertTextEquals("worker-1 · Subtask failed")
        rule.onNodeWithTag("agent-update-status-update_3").assertTextEquals("Failed")
        rule.onNodeWithTag("agent-update-body-update_3").assertDoesNotExist()

        rule.onNodeWithTag("agent-update-toggle-update_3").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("agent-update-text-update_3").assertExists()
        rule.onNodeWithText("Closing message: provider error", substring = true).assertExists()
    }

    @Test
    fun historySnapshotAndLiveAdditionsStayInConversationOrderAndKeepExistingExpansion() {
        val first = ChatFixtures.agentUpdate(
            id = "update_1",
            text = "First update body",
            update = AgentUpdate(
                family = "agentTeam",
                type = "teamCreated",
                title = "Agent team created",
                label = "Review Team",
                summary = "Team plan",
                status = "running",
                statusLabel = "Running",
            ),
            createdAt = 15,
        )
        val second = ChatFixtures.agentUpdate(
            id = "update_2",
            text = "Second update body",
            update = AgentUpdate(
                family = "agentTeam",
                type = "teamMessage",
                title = "Team message received",
                label = "Bob",
                summary = "Peer note",
                status = "running",
                statusLabel = "Running",
            ),
            createdAt = 25,
        )
        val third = ChatFixtures.agentUpdate(
            id = "update_3",
            text = "Third update body",
            update = AgentUpdate(
                family = "agentTeam",
                type = "memberMessage",
                title = "Agent Teams message",
                label = "Alice",
                summary = "Finished review",
                status = "completed",
                statusLabel = "Completed",
            ),
            createdAt = 30,
        )
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = listOf(
                    ChatFixtures.user("u1", createdAt = 10),
                    first,
                    ChatFixtures.assistant("a1", createdAt = 20),
                    second,
                ),
            ),
        )
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        // Historical/reconnected snapshot: every update starts collapsed.
        rule.onNodeWithTag("agent-update-toggle-update_1").assertExists()
        rule.onNodeWithTag("agent-update-toggle-update_2").assertExists()
        rule.onNodeWithTag("agent-update-body-update_1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_2").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_3").assertDoesNotExist()

        // Expand the first update, then let a live transcript snapshot append a
        // third update in order.
        rule.onNodeWithTag("agent-update-toggle-update_1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("agent-update-body-update_1").assertExists()
        holder.value = holder.value.copy(items = holder.value.items + third)
        rule.waitForIdle()

        // Live addition is collapsed by default; the already-expanded row stays open.
        rule.onNodeWithTag("agent-update-toggle-update_3").assertExists()
        rule.onNodeWithTag("agent-update-body-update_1").assertExists()
        rule.onNodeWithTag("agent-update-body-update_2").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_3").assertDoesNotExist()

        // Conversation order follows the transcript items, not update arrival.
        assertTrue("user before first update", top("item-u1") < top("item-update_1"))
        assertTrue("first update before assistant", top("item-update_1") < top("item-a1"))
        assertTrue("assistant before second update", top("item-a1") < top("item-update_2"))
        assertTrue("second update before live third update", top("item-update_2") < top("item-update_3"))
    }

    @Test
    fun agentUpdatesStayTopLevelAndWorkDetailsGroupingAndActionsAreUnchanged() {
        val update = AgentUpdate(
            family = "agentTeam",
            type = "teamNotice",
            title = "Agent Teams notice",
            label = "Review Team",
            summary = "Plan approval",
            status = "running",
            statusLabel = "Approved",
        )
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    items = listOf(
                        ChatFixtures.user("u1", createdAt = 10),
                        ChatFixtures.thinking("th1", text = "thinking details", createdAt = 15, status = "complete"),
                        ChatFixtures.agentUpdate(
                            id = "update_1",
                            text = "Plan approved\nFull notice detail",
                            update = update,
                            createdAt = 16,
                        ),
                        ChatFixtures.tool("t1", output = "tool output", createdAt = 17, status = "completed"),
                        ChatFixtures.assistant("a1", createdAt = 20),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag("work-details-group-th1"))
        rule.waitForIdle()

        // Work details group and the agent update are independent top-level rows.
        rule.onNodeWithTag("work-details-toggle-th1").assertExists()
        rule.onNodeWithTag("agent-update-toggle-update_1").assertExists()
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_1").assertDoesNotExist()

        // Expanding the agent update leaves the Work details group collapsed.
        rule.onNodeWithTag("agent-update-toggle-update_1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("agent-update-body-update_1").assertExists()
        rule.onNodeWithTag("item-th1").assertDoesNotExist()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()

        // Work details still expands on its own, with member rows collapsed and
        // no action symbols until a member is fully shown.
        rule.onNodeWithTag("work-details-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-th1").assertExists()
        // The agent update split the work: t1 lives in its own group, not th1.
        rule.onNodeWithTag("item-t1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_1").assertExists()
        rule.onNodeWithTag("copy-thinking-th1").assertDoesNotExist()

        rule.onNodeWithTag("thinking-toggle-th1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("copy-thinking-th1").assertExists()
        rule.onNodeWithTag("copy-update_1").assertExists()

        // The split t1 group expands on its own; its member row stays collapsed.
        rule.onNodeWithTag("work-details-toggle-t1").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-t1").assertExists()
        rule.onNodeWithTag("copy-tool-t1").assertDoesNotExist()
    }

    @Test
    fun unsupportedHostKeepsPlainNoticeRenderingForStrayAgentUpdatePayload() {
        val payload = AgentUpdate(
            family = "agentTeam",
            type = "memberMessage",
            title = "Agent Teams message",
            label = "Alice",
            summary = "Plan approved",
            status = "running",
        )
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    capabilities = UiFixtures.piLike,
                    items = listOf(
                        ChatFixtures.user("u1", createdAt = 10),
                        ChatFixtures.notice("n1", text = "Plain system notice", createdAt = 12),
                        ChatFixtures.agentUpdate(
                            id = "update_1",
                            text = "Fallback update body",
                            update = payload,
                            createdAt = 15,
                        ),
                        ChatFixtures.assistant("a1", createdAt = 20),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        // No collapsed/expandable agent row exists without capabilities.agentUpdates.
        rule.onNodeWithTag("agent-update-toggle-update_1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-title-update_1").assertDoesNotExist()
        rule.onNodeWithTag("agent-update-body-update_1").assertDoesNotExist()

        // The old-client plain notice fallback preserves the durable text and action.
        rule.onNodeWithTag("item-update_1").assertExists()
        rule.onNodeWithText("Fallback update body").assertExists()
        rule.onNodeWithTag("item-n1").assertExists()
        rule.onNodeWithText("Plain system notice").assertExists()
        rule.onNodeWithTag("copy-update_1").assertExists().assertContentDescriptionEquals("Copy notice")
    }

    @Test
    fun plainNoticeWithoutAgentUpdateStaysAPlainNoticeOnCapableHosts() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(
                    capabilities = UiFixtures.full,
                    items = listOf(
                        ChatFixtures.user("u1", createdAt = 10),
                        ChatFixtures.notice("n1", text = "Plain system notice", createdAt = 12),
                        ChatFixtures.assistant("a1", createdAt = 20),
                    ),
                ),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("agent-update-toggle-n1").assertDoesNotExist()
        rule.onNodeWithTag("item-n1").assertExists()
        rule.onNodeWithText("Plain system notice").assertExists()
        rule.onNodeWithTag("copy-n1").assertExists().assertContentDescriptionEquals("Copy notice")
    }
}
