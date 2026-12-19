package dev.agentlan.mobile.ui.workspaces

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.ui.UiFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the "new chat" workspace picker: known workspaces,
 * folder browsing, capability gating (browse/create), errors and callbacks.
 */
@RunWith(AndroidJUnit4::class)
class WorkspacePickerContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val site = UiFixtures.workspace("/home/me/site", "site")
    private val api = UiFixtures.workspace("/home/me/api", "api")

    private fun state(
        caps: Capabilities = UiFixtures.full,
        known: List<dev.agentlan.mobile.proto.Workspace> = listOf(site, api),
        knownLoading: Boolean = false,
        knownLoaded: Boolean = true,
        knownError: String? = null,
        browseLoading: Boolean = false,
        browseLoaded: Boolean = false,
        browsePath: String? = null,
        browseParent: String? = null,
        browseEntries: List<dev.agentlan.mobile.proto.WorkspaceEntry> = emptyList(),
        browseTruncated: Boolean = false,
        browseError: String? = null,
        creating: Boolean = false,
        createError: String? = null,
    ) = WorkspacePickerState(
        capabilities = caps,
        known = known,
        knownLoading = knownLoading,
        knownLoaded = knownLoaded,
        knownError = knownError,
        browseLoading = browseLoading,
        browseLoaded = browseLoaded,
        browsePath = browsePath,
        browseParent = browseParent,
        browseEntries = browseEntries,
        browseTruncated = browseTruncated,
        browseError = browseError,
        creating = creating,
        createError = createError,
    )

    private fun setContent(state: WorkspacePickerState, actions: WorkspacePickerActions = WorkspacePickerActions()) {
        rule.setContent { WorkspacePickerContent(state = state, actions = actions) }
    }

    private fun scrollToTag(tag: String) {
        rule.onNodeWithTag("workspace-list").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun scrollToText(text: String) {
        rule.onNodeWithTag("workspace-list").performScrollToNode(hasText(text, substring = true))
        rule.waitForIdle()
    }

    @Test
    fun knownWorkspacesAreListedAndStartingOneOpensTheChat() {
        var started: String? = null
        setContent(state(caps = UiFixtures.piLike.copy(browse = false)), WorkspacePickerActions(onStartInPath = { started = it }))
        rule.onNodeWithText("New chat").assertExists()
        rule.onNodeWithText("Known workspaces").assertExists()
        rule.onNodeWithText("site").assertExists()
        rule.onNodeWithText("/home/me/site").assertExists()
        rule.onNodeWithText("api").assertExists()
        rule.onNodeWithText("Browse computer folders").assertDoesNotExist()

        scrollToTag("workspace-/home/me/site")
        rule.onNodeWithTag("workspace-/home/me/site").performClick()
        assertEquals("/home/me/site", started)
    }

    @Test
    fun browseSectionAppearsOnlyWhenTheHostAdvertisesBrowse() {
        val holder = mutableStateOf(state(caps = UiFixtures.piLike.copy(browse = false)))
        rule.setContent { WorkspacePickerContent(state = holder.value, actions = WorkspacePickerActions()) }
        rule.onNodeWithText("Browse computer folders").assertDoesNotExist()

        holder.value = state(
            caps = UiFixtures.full,
            browseLoaded = true,
            browsePath = "/home/me",
            browseParent = null,
            browseEntries = listOf(UiFixtures.entry("projects", "/home/me/projects")),
        )
        rule.waitForIdle()
        rule.onNodeWithText("Browse computer folders").assertExists()
        rule.onNodeWithText("/home/me").assertExists()
        scrollToTag("browse-entry-/home/me/projects")
        rule.onNodeWithText("projects").assertExists()
        rule.onNodeWithTag("browse-entry-/home/me/projects").assertExists()
    }

    @Test
    fun folderBrowsingNavigatesUpAndStartsInTheCurrentFolder() {
        var entered: String? = null
        var started: String? = null
        var ups = 0
        val actions = WorkspacePickerActions(
            onEnterEntry = { entered = it.path },
            onStartInPath = { started = it },
            onBrowseUp = { ups += 1 },
        )
        setContent(
            state(
                browseLoaded = true,
                browsePath = "/home/me/projects",
                browseParent = "/home/me",
                browseEntries = listOf(
                    UiFixtures.entry("site", "/home/me/projects/site"),
                    UiFixtures.entry("api", "/home/me/projects/api"),
                ),
            ),
            actions,
        )
        scrollToTag("use-folder")
        rule.onNodeWithText("/home/me/projects").assertExists()
        scrollToTag("browse-entry-/home/me/projects/api")
        rule.onNodeWithTag("browse-entry-/home/me/projects/api").performClick()
        assertEquals("/home/me/projects/api", entered)

        scrollToTag("browse-up")
        rule.onNodeWithTag("browse-up").performClick()
        assertEquals(1, ups)

        scrollToTag("use-folder")
        rule.onNodeWithTag("use-folder").performClick()
        assertEquals("/home/me/projects", started)
        rule.onNodeWithText("No folders inside this folder.").assertDoesNotExist()
    }

    @Test
    fun browseRootDisablesUpAndEmptyFolderExplainsItself() {
        setContent(
            state(
                browseLoaded = true,
                browsePath = "/home/me",
                browseParent = null,
                browseEntries = emptyList(),
            ),
        )
        scrollToTag("browse-up")
        rule.onNodeWithTag("browse-up").assertIsNotEnabled()
        scrollToTag("use-folder")
        rule.onNodeWithTag("use-folder").assertExists()
        scrollToText("No folders inside this folder.")
        rule.onNodeWithText("No folders inside this folder.").assertExists()
    }

    @Test
    fun withoutCreateCapabilityStartActionsAreUnavailable() {
        var started: String? = null
        val caps = UiFixtures.full.copy(create = false)
        setContent(
            state(
                caps = caps,
                browseLoaded = true,
                browsePath = "/home/me",
                browseEntries = listOf(UiFixtures.entry("projects", "/home/me/projects")),
            ),
            WorkspacePickerActions(onStartInPath = { started = it }),
        )
        rule.onNodeWithText("Not supported yet: this host cannot create chats.").assertExists()
        rule.onNodeWithText("Start").assertDoesNotExist()
        scrollToTag("use-folder")
        rule.onNodeWithTag("use-folder").assertIsNotEnabled()
        // Browsing itself stays available; starting a chat is what is gated.
        scrollToTag("browse-entry-/home/me/projects")
        rule.onNodeWithTag("browse-entry-/home/me/projects").performClick()
        assertNull(started)
    }

    @Test
    fun knownWorkspaceErrorsCanBeRetried() {
        var knownRetries = 0
        setContent(
            state(known = emptyList(), knownError = "Not connected to Desk Host.", knownLoaded = true),
            WorkspacePickerActions(onRetryKnown = { knownRetries += 1 }),
        )
        scrollToText("Not connected to Desk Host.")
        rule.onNodeWithText("Not connected to Desk Host.").assertExists()
        scrollToText("Retry")
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, knownRetries)
    }

    @Test
    fun emptyKnownListPointsAtBrowsingWhenSupported() {
        setContent(
            state(
                caps = UiFixtures.full,
                known = emptyList(),
                knownLoaded = true,
                browseLoaded = true,
                browsePath = "/home/me",
            ),
        )
        rule.onNodeWithText(
            "This host has no recent workspaces. Browse computer folders to choose one.",
        ).assertExists()
    }

    @Test
    fun emptyKnownListWithoutBrowseShowsPlainHint() {
        setContent(
            state(caps = UiFixtures.piLike.copy(browse = false), known = emptyList(), knownLoaded = true),
        )
        rule.onNodeWithText("This host has no recent workspaces.").assertExists()
        rule.onNodeWithText("Browse computer folders").assertDoesNotExist()
    }

    @Test
    fun loadingStatesShowProgressLabels() {
        val holder = mutableStateOf(state(known = emptyList(), knownLoading = true, knownLoaded = false))
        rule.setContent { WorkspacePickerContent(state = holder.value, actions = WorkspacePickerActions()) }
        rule.onNodeWithText("Loading workspaces…").assertExists()

        holder.value = state(
            known = emptyList(),
            knownLoaded = true,
            browseLoading = true,
            browseLoaded = false,
        )
        rule.waitForIdle()
        scrollToText("Loading folders…")
        rule.onNodeWithText("Loading folders…").assertExists()
    }

    @Test
    fun browseErrorsCanBeRetriedAtTheCurrentPath() {
        var browseRetries = 0
        setContent(
            state(
                browseLoaded = true,
                browsePath = "/home/me/secret",
                browseError = "That folder is outside the allowed roots.",
            ),
            WorkspacePickerActions(onRetryBrowse = { browseRetries += 1 }),
        )
        scrollToText("That folder is outside the allowed roots.")
        rule.onNodeWithText("That folder is outside the allowed roots.").assertExists()
        scrollToText("/home/me/secret")
        rule.onNodeWithText("/home/me/secret").assertExists()
        scrollToText("Retry")
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, browseRetries)
    }

    @Test
    fun createErrorsAreShownAndDismissible() {
        var dismissals = 0
        setContent(
            state(createError = "That folder is not allowed."),
            WorkspacePickerActions(onDismissCreateError = { dismissals += 1 }),
        )
        rule.onNodeWithText("That folder is not allowed.").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun backButtonInvokesOnBack() {
        var backs = 0
        setContent(state(), WorkspacePickerActions(onBack = { backs += 1 }))
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun truncatedListingAndMissingKnownFolderAreExplained() {
        val missing = UiFixtures.workspace("/home/me/old", "old", exists = false)
        setContent(
            state(
                known = listOf(missing),
                browseLoaded = true,
                browsePath = "/home/me",
                browseEntries = listOf(UiFixtures.entry("projects", "/home/me/projects")),
                browseTruncated = true,
            ),
        )
        scrollToTag("workspace-/home/me/old")
        rule.onNodeWithText("This folder no longer exists on the host.").assertExists()
        scrollToText("Only the first folders are shown.")
        rule.onNodeWithText("Only the first folders are shown. Open a folder above or browse deeper.").assertExists()
    }
}
