package dev.agentlan.mobile.ui.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.TeamMember
import dev.agentlan.mobile.proto.TeamState
import dev.agentlan.mobile.proto.TeamTask
import dev.agentlan.mobile.ui.UiFixtures
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the read-only built-in Agent Teams surface: the
 * capability/state-gated Team chip, mode status, projection failure banner,
 * member roster, counts, task board fields, word-bounded descriptions, live
 * replacement and the absence of any task-edit or Team-mode controls.
 */
@RunWith(AndroidJUnit4::class)
class TeamSheetUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun task(
        id: String = "task-1",
        revision: Int? = 1,
        subject: String = "Audit search API",
        description: String? = "Complete details and acceptance criteria.",
        status: String = "pending",
        owner: String? = "reviewer",
        blockedBy: List<String> = emptyList(),
        writeScopes: List<String> = emptyList(),
        ready: Boolean? = null,
        warnings: List<String> = emptyList(),
    ) = TeamTask(
        id = id,
        revision = revision,
        subject = subject,
        description = description,
        status = status,
        owner = owner,
        ownerId = null,
        blockedBy = blockedBy,
        writeScopes = writeScopes,
        ready = ready,
        warnings = warnings,
    )

    private fun team(
        enabled: Boolean = true,
        tasks: List<TeamTask> = emptyList(),
        members: List<TeamMember> = emptyList(),
        failure: String? = null,
    ) = TeamState(
        enabled = enabled,
        teamId = "s1",
        failure = failure,
        members = members,
        tasks = tasks,
    )

    private fun textOf(tag: String): String =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }
            .orEmpty()

    private fun descriptionOf(tag: String): String? =
        rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
            ?.firstOrNull()

    private fun renderSheet(team: TeamState) {
        rule.setContent {
            TeamSheetContent(team = team, sessionId = "s1")
        }
        rule.waitForIdle()
    }

    @Test
    fun chipIsCapabilityAndStateGatedAndOpensTheSheet() {
        var opened = 0
        val enabled = team(
            tasks = listOf(
                task(id = "task-1", status = "completed", ready = false),
                task(id = "task-2", status = "pending", ready = true),
            ),
        )
        val teamHolder = mutableStateOf<TeamState?>(enabled)
        val capabilityHolder = mutableStateOf(UiFixtures.full)

        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(team = teamHolder.value, capabilities = capabilityHolder.value),
                actions = ChatActions(onTeamClick = { opened += 1 }),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("team-chip").assertExists()
        rule.onNodeWithTag("team-chip-text").assertTextEquals("Team 1/2")
        assertEquals(TeamBoard.chipDescription(enabled), descriptionOf("team-chip"))
        rule.onNodeWithTag("team-chip").performClick()
        assertEquals(1, opened)

        // Disabled with retained tasks remains visible as "Team off".
        teamHolder.value = team(enabled = false, tasks = listOf(task(status = "completed", ready = false)))
        rule.waitForIdle()
        rule.onNodeWithTag("team-chip-text").assertTextEquals("Team off")

        // Failure wins the compact chip label.
        teamHolder.value = team(enabled = true, failure = "persisted task record is invalid")
        rule.waitForIdle()
        rule.onNodeWithTag("team-chip-text").assertTextEquals("Team !")

        // Disabled with no retained tasks/failure stays hidden.
        teamHolder.value = team(enabled = false)
        rule.waitForIdle()
        rule.onNodeWithTag("team-chip").assertDoesNotExist()
        rule.onNodeWithTag("team-chip-text").assertDoesNotExist()

        // A host without capabilities.agentTeams never shows Team UI even with cached state.
        teamHolder.value = enabled
        capabilityHolder.value = UiFixtures.full.copy(agentTeams = false)
        rule.waitForIdle()
        rule.onNodeWithTag("team-chip").assertDoesNotExist()

        // No host Team state (Pi, older hosts, child chats) hides the chip.
        capabilityHolder.value = UiFixtures.piLike
        teamHolder.value = null
        rule.waitForIdle()
        rule.onNodeWithTag("team-chip").assertDoesNotExist()
    }

    @Test
    fun sheetShowsModeFailureMembersCountsAndTaskFieldsReadOnly() {
        val team = team(
            enabled = true,
            failure = "persisted task record is invalid",
            members = listOf(
                TeamMember(id = "m1", name = "reviewer", role = "review DSH 0.4", status = "running"),
                TeamMember(id = "m2", name = "lead", status = "completed"),
            ),
            tasks = listOf(
                task(id = "task-1", revision = 1, subject = "Design done", description = null, status = "completed", owner = "lead", ready = false),
                task(
                    id = "task-2",
                    revision = 2,
                    subject = "Audit search API",
                    description = "Audit the search service and document the result.",
                    status = "pending",
                    owner = null,
                    blockedBy = listOf("task-0", "task-1"),
                    writeScopes = listOf("hosts/dsh/src"),
                    ready = false,
                    warnings = listOf("write scopes overlap with task-1"),
                ),
                task(id = "task-3", revision = 1, subject = "Fix UI", status = "pending", owner = "reviewer", ready = true),
            ),
        )
        renderSheet(team)

        rule.onNodeWithTag("team-sheet").assertExists()
        rule.onNodeWithTag("team-mode").assertTextEquals("On").assertHasNoClickAction()
        rule.onNodeWithTag("team-failure").assertExists()
        rule.onNodeWithText("Some saved task records are invalid. Showing the last valid board.").assertExists()
        rule.onNodeWithText("persisted task record is invalid").assertExists()
        rule.onNodeWithTag("team-members").assertTextEquals("Members")
        rule.onNodeWithTag("team-member-0").assertTextEquals("reviewer · review DSH 0.4 · Running")
        rule.onNodeWithTag("team-member-1").assertTextEquals("lead · Completed")
        rule.onNodeWithTag("team-counts").assertTextEquals("1 of 3 completed · 2 pending")

        // Completed task: status, subject, owner, no pending readiness label.
        rule.onNodeWithTag("team-task-status-task-1").assertTextEquals("Completed")
        rule.onNodeWithTag("team-task-subject-task-1").assertTextEquals("Design done")
        rule.onNodeWithTag("team-task-owner-task-1").assertTextEquals("Owner: lead")
        rule.onNodeWithTag("team-task-ready-task-1").assertDoesNotExist()

        // Blocked pending task: status, subject, unassigned owner, blocked summary,
        // warnings and a word-bounded collapsed description preview.
        rule.onNodeWithTag("team-task-status-task-2").assertTextEquals("Pending")
        rule.onNodeWithTag("team-task-subject-task-2").assertTextEquals("Audit search API")
        rule.onNodeWithTag("team-task-owner-task-2").assertTextEquals("Owner: Unassigned")
        rule.onNodeWithTag("team-task-ready-task-2").assertTextEquals("Blocked")
        rule.onNodeWithTag("team-task-blockers-task-2").assertTextEquals("Blocked by task-0, task-1")
        rule.onNodeWithTag("team-task-warning-task-2-0").assertTextEquals("Warning: write scopes overlap with task-1")
        assertEquals(
            "Audit the search service and document the result.",
            textOf("team-task-description-preview-task-2"),
        )
        assertEquals(
            "Task, Audit search API, Pending, Owner: Unassigned, Blocked, 1 warning",
            descriptionOf("team-task-toggle-task-2"),
        )
        // Ready pending task shows "Ready".
        rule.onNodeWithTag("team-task-ready-task-3").assertTextEquals("Ready")
        rule.onNodeWithTag("team-task-blockers-task-3").assertDoesNotExist()

        // Expanding the blocked task reveals full description, resolved blockers,
        // write scopes, all warnings and metadata.
        rule.onNodeWithTag("team-task-toggle-task-2").performClick()
        rule.waitForIdle()
        assertEquals(
            "expanded",
            rule.onNodeWithTag("team-task-toggle-task-2").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        rule.onNodeWithTag("team-task-details-task-2").assertExists()
        rule.onNodeWithTag("team-task-description-task-2").assertTextEquals("Audit the search service and document the result.")
        rule.onNodeWithTag("team-task-blocker-task-2-0").assertTextEquals("task-0")
        rule.onNodeWithTag("team-task-blocker-task-2-1").assertTextEquals("task-1: Design done (Completed)")
        rule.onNodeWithTag("team-task-scopes-task-2").assertTextEquals("Write scopes: hosts/dsh/src")
        rule.onNodeWithTag("team-task-warnings-all-task-2-0").assertTextEquals("Warning: write scopes overlap with task-1")
        rule.onNodeWithTag("team-task-meta-task-2").assertTextEquals("task-2 · revision 2")

        // Read-only surface: no Team toggle, task-edit controls or custom/skip controls.
        rule.onNodeWithText("Claim").assertDoesNotExist()
        rule.onNodeWithText("Complete").assertDoesNotExist()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Use Agent Teams").assertDoesNotExist()
        // Only the three task expanders carry click actions in the sheet.
        assertEquals(
            3,
            rule.onAllNodes(hasClickAction() and hasTestTagPrefix("team-task-toggle-")).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun offModeHidesRetainedTasksShowsNoteAndMembers() {
        val team = team(
            enabled = false,
            members = listOf(TeamMember(name = "reviewer", status = "inactive")),
            tasks = listOf(task(id = "task-1", status = "pending", ready = true)),
        )
        renderSheet(team)
        rule.onNodeWithTag("team-mode").assertTextEquals("Off")
        rule.onNodeWithTag("team-off-note").assertTextEquals(
            "Agent Teams is off. Turn it on in DSH web to use shared tasks.",
        )
        rule.onNodeWithTag("team-member-0").assertTextEquals("reviewer · Inactive")
        rule.onNodeWithTag("team-task-task-1").assertDoesNotExist()
        rule.onNodeWithTag("team-counts").assertDoesNotExist()
        rule.onNodeWithTag("team-empty").assertDoesNotExist()
    }

    @Test
    fun enabledEmptyBoardShowsEmptyStateAndLiveReplacementUpdatesRows() {
        val holder = mutableStateOf(
            team(enabled = true, tasks = listOf(task(id = "task-1", subject = "First", status = "pending", ready = true))),
        )
        rule.setContent {
            TeamSheetContent(team = holder.value, sessionId = "s1")
        }
        rule.waitForIdle()
        assertEquals("0 of 1 completed · 1 pending", textOf("team-counts"))
        rule.onNodeWithTag("team-task-subject-task-1").assertTextEquals("First")
        rule.onNodeWithTag("team-task-status-task-1").assertTextEquals("Pending")

        // Live `team` replacement updates rows and counts in place.
        holder.value = team(
            enabled = true,
            tasks = listOf(task(id = "task-1", subject = "First (updated)", status = "completed", ready = false)),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("team-task-subject-task-1").assertTextEquals("First (updated)")
        rule.onNodeWithTag("team-task-status-task-1").assertTextEquals("Completed")
        assertEquals("1 of 1 completed", textOf("team-counts"))
        rule.onNodeWithTag("team-task-ready-task-1").assertDoesNotExist()

        // Empty board state when all tasks are gone.
        holder.value = team(enabled = true)
        rule.waitForIdle()
        rule.onNodeWithTag("team-empty").assertTextEquals("No shared tasks yet.")
        rule.onNodeWithTag("team-counts").assertDoesNotExist()
    }

    @Test
    fun longDescriptionIsWordBoundedInCollapsedPreviewAndExpandedDetails() {
        // ~4700 characters, over the expanded-description bound, on word tokens.
        val longDescription = (1..600).joinToString(" ") { "word$it" }
        val team = team(
            enabled = true,
            tasks = listOf(task(id = "task-1", description = longDescription, status = "pending", ready = true)),
        )
        renderSheet(team)

        // Collapsed preview is a single word-bounded line from TeamBoard.
        val preview = textOf("team-task-description-preview-task-1")
        assertEquals(TeamBoard.descriptionPreview(longDescription), preview)
        assertEquals(true, preview.length <= TeamBoard.DESCRIPTION_PREVIEW_CHARS)
        rule.onNodeWithTag("team-task-toggle-task-1").performClick()
        rule.waitForIdle()

        // Expanded description is bounded to DESCRIPTION_BOUND_CHARS on a word boundary.
        val bounded = textOf("team-task-description-task-1")
        assertEquals(TeamBoard.boundDescription(longDescription), bounded)
        assertEquals(true, bounded.length <= TeamBoard.DESCRIPTION_BOUND_CHARS)
        rule.onNodeWithTag("team-task-description-toggle-task-1").assertExists()
        rule.onNodeWithTag("team-task-description-toggle-task-1").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(longDescription, textOf("team-task-description-task-1"))
        rule.onNodeWithTag("team-task-description-toggle-task-1").assertExists()
    }

    private fun hasTestTagPrefix(prefix: String) = SemanticsMatcher("testTag starts with $prefix") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }
}
