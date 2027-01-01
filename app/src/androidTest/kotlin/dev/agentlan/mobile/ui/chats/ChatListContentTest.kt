package dev.agentlan.mobile.ui.chats

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.SearchResultItem
import dev.agentlan.mobile.ui.UiFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the chat list: capability gating of sections and row
 * actions, search states, offline cache states and navigation callbacks. The
 * content is a pure function of state + callbacks, so no host is needed.
 */
@RunWith(AndroidJUnit4::class)
class ChatListContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val pinned = UiFixtures.session("p1", "Pinned chat", updatedAt = 30, pinned = true)
    private val regular = UiFixtures.session("a1", "Regular chat", updatedAt = 20, preview = "Regular preview")
    private val bug = UiFixtures.session("b1", "Bug fix", updatedAt = 25, preview = "Login error")
    private val archived = UiFixtures.session("r1", "Old chat", updatedAt = 10, archived = true)
    private val allSessions = listOf(pinned, regular, bug, archived)

    private fun state(
        caps: dev.agentlan.mobile.proto.Capabilities = UiFixtures.piLike,
        sessions: List<dev.agentlan.mobile.proto.SessionSummary> = allSessions,
        connection: ChatConnectionUi = ChatConnectionUi.Online,
        cachedAt: Long? = 1_000L,
        drafts: Map<String, String> = emptyMap(),
        notice: String? = null,
        query: String = "",
        search: SearchState = SearchState(),
        loading: Boolean = false,
        refreshing: Boolean = false,
    ) = ChatListState(
        sessions = sessions,
        sections = groupSessions(sessions, caps),
        capabilities = caps,
        drafts = drafts,
        connection = connection,
        cachedAt = cachedAt,
        notice = notice,
        query = query,
        search = search,
        loading = loading,
        refreshing = refreshing,
    )

    private fun scrollToTag(tag: String) {
        rule.onNodeWithTag("chat-list").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun scrollToText(text: String) {
        rule.onNodeWithTag("chat-list").performScrollToNode(hasText(text, substring = true))
        rule.waitForIdle()
    }

    private fun setContent(state: ChatListState, actions: ChatListActions = ChatListActions()) {
        rule.setContent {
            ChatListContent(
                state = state,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = actions,
            )
        }
    }

    @Test
    fun piLikeHostShowsNoPinnedOrArchivedSectionsAndOnlyRenameDeleteActions() {
        setContent(state(UiFixtures.piLike))
        rule.onNodeWithText("Pinned").assertDoesNotExist()
        rule.onNodeWithText("Archived").assertDoesNotExist()
        rule.onNodeWithText("Chats").assertDoesNotExist()
        rule.onNodeWithText("Pinned chat").assertExists()
        scrollToText("Old chat")
        rule.onNodeWithText("Old chat").assertExists()
        scrollToText("Regular chat")
        rule.onNodeWithText("Regular chat").assertExists()
        scrollToText("Bug fix")
        rule.onNodeWithText("Bug fix").assertExists()

        scrollToTag("chat-actions-b1")
        rule.onNodeWithTag("chat-actions-b1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Rename").assertExists()
        rule.onNodeWithText("Delete").assertExists()
        rule.onNodeWithText("Pin").assertDoesNotExist()
        rule.onNodeWithText("Unpin").assertDoesNotExist()
        rule.onNodeWithText("Archive").assertDoesNotExist()
        rule.onNodeWithText("Unarchive").assertDoesNotExist()
    }

    @Test
    fun fullCapabilityHostShowsPinnedChatsArchivedSectionsAndMatchingActions() {
        val pinnedToggles = mutableListOf<String>()
        val archiveToggles = mutableListOf<String>()
        val actions = ChatListActions(
            onTogglePin = { pinnedToggles.add(it.id) },
            onToggleArchive = { archiveToggles.add(it.id) },
        )
        setContent(state(UiFixtures.full), actions)
        scrollToTag("section-pinned")
        rule.onNodeWithTag("section-pinned").assertExists()
        rule.onNodeWithText("Pinned").assertExists()
        scrollToTag("section-chats")
        rule.onNodeWithTag("section-chats").assertExists()
        rule.onNodeWithText("Chats").assertExists()
        scrollToTag("section-archived")
        rule.onNodeWithTag("section-archived").assertExists()
        rule.onNodeWithText("Archived").assertExists()

        scrollToTag("chat-actions-b1")
        rule.onNodeWithTag("chat-actions-b1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Pin").assertExists()
        rule.onNodeWithText("Archive").assertExists()
        rule.onNodeWithText("Rename").assertExists()
        rule.onNodeWithText("Delete").assertExists()
        rule.onNodeWithText("Pin").performClick()
        rule.waitForIdle()
        assertEquals(listOf("b1"), pinnedToggles)
        assertEquals(emptyList<String>(), archiveToggles)

        scrollToTag("chat-actions-p1")
        rule.onNodeWithTag("chat-actions-p1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Unpin").assertExists()
        rule.onNodeWithText("Pin").assertDoesNotExist()
        rule.onNodeWithText("Unpin").performClick()
        rule.waitForIdle()
        assertEquals(listOf("b1", "p1"), pinnedToggles)

        scrollToTag("chat-actions-r1")
        rule.onNodeWithTag("chat-actions-r1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Unarchive").assertExists()
        rule.onNodeWithText("Archive").assertDoesNotExist()
        rule.onNodeWithText("Unarchive").performClick()
        rule.waitForIdle()
        assertEquals(listOf("r1"), archiveToggles)
    }

    @Test
    fun rowChipAndRefreshInvokeTheirCallbacks() {
        var opened: String? = null
        var connections = 0
        var refreshed = 0
        val actions = ChatListActions(
            onOpenSession = { opened = it.id },
            onOpenConnections = { connections += 1 },
            onRefresh = { refreshed += 1 },
        )
        setContent(state(), actions)
        scrollToTag("chat-row-a1")
        rule.onNodeWithTag("chat-row-a1").performClick()
        assertEquals("a1", opened)
        rule.onNodeWithTag("connection-chip").performClick()
        assertEquals(1, connections)
        rule.onNodeWithContentDescription("Refresh chats").performClick()
        assertEquals(1, refreshed)
    }

    @Test
    fun pullGestureInvokesTheSameRefreshCallbackOnceAndArrowDoesToo() {
        var refreshes = 0
        var clock = 1_000L
        rule.setContent {
            ChatListContent(
                state = state(),
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(onRefresh = { refreshes += 1 }),
                now = { clock },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chat-list").performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 500)
        }
        rule.waitForIdle()
        assertEquals("a pull past the threshold triggers one refresh", 1, refreshes)

        // The arrow is the same refresh path, not throttled by the pull gate.
        clock = 1_100L
        rule.onNodeWithContentDescription("Refresh chats").performClick()
        rule.waitForIdle()
        assertEquals(2, refreshes)
    }

    @Test
    fun pullBelowThresholdAndCooldownDoNotRefresh() {
        var refreshes = 0
        var clock = 1_000L
        val holder = mutableStateOf(state())
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(onRefresh = { refreshes += 1 }),
                now = { clock },
            )
        }
        rule.waitForIdle()
        // A tiny drag before the 80dp threshold cancels with no refresh.
        rule.onNodeWithTag("chat-list").performTouchInput {
            swipeDown(startY = top + 4f, endY = top + 20f, durationMillis = 200)
        }
        rule.waitForIdle()
        assertEquals(0, refreshes)

        rule.onNodeWithTag("chat-list").performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 500)
        }
        rule.waitForIdle()
        assertEquals(1, refreshes)
        // Within 500ms the pull gate rejects a second pull.
        clock = 1_300L
        rule.onNodeWithTag("chat-list").performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 500)
        }
        rule.waitForIdle()
        assertEquals(1, refreshes)
        // After the 500ms cooldown a new pull is accepted.
        clock = 1_500L
        rule.onNodeWithTag("chat-list").performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 500)
        }
        rule.waitForIdle()
        assertEquals(2, refreshes)
    }

    @Test
    fun offlineAndSearchStatesDoNotRefreshOnAPullGesture() {
        var refreshes = 0
        val holder = mutableStateOf(state(connection = ChatConnectionUi.Offline("No route")))
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(onRefresh = { refreshes += 1 }),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chat-list").performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 500)
        }
        rule.waitForIdle()
        assertEquals(0, refreshes)

        holder.value = state(query = "Regular", search = SearchState(performed = true))
        rule.waitForIdle()
        rule.onNodeWithTag("search-field").assertExists()
        rule.onNodeWithTag("chat-list").assertDoesNotExist()
        rule.onRoot().performTouchInput {
            swipeDown(startY = top + 10f, endY = bottom - 10f, durationMillis = 500)
        }
        rule.waitForIdle()
        assertEquals(0, refreshes)
    }

    @Test
    fun refreshArrowAnnouncesSyncingIsDisabledAndShowsThePullIndicatorWhileRefreshing() {
        val holder = mutableStateOf(state(refreshing = true))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.onNodeWithTag("refresh-button").assertIsNotEnabled()
        rule.onNodeWithTag("refresh-icon", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Refreshing chats").assertExists()
        assertEquals(
            "Syncing",
            rule.onNodeWithTag("refresh-button").fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.StateDescription),
        )
        rule.onNodeWithTag("pull-refresh-indicator").assertExists()

        // Loading uses the same syncing arrow; idle returns to the static Refresh label.
        holder.value = state(loading = true, refreshing = false, sessions = emptyList())
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.onNodeWithTag("refresh-button").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Refreshing chats").assertExists()
        assertEquals(
            "Syncing",
            rule.onNodeWithTag("refresh-button").fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.StateDescription),
        )

        holder.value = state()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.onNodeWithTag("refresh-button").assertIsEnabled()
        rule.onNodeWithContentDescription("Refresh chats").assertExists()
        assertFalse(
            rule.onNodeWithTag("refresh-button").fetchSemanticsNode().config
                .contains(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun searchFieldIsHiddenWhenTheHostDoesNotAdvertiseSearch() {
        setContent(state(UiFixtures.piLike.copy(search = false)))
        rule.onNodeWithTag("search-field").assertDoesNotExist()
        rule.onNodeWithText("Regular chat").assertExists()
    }

    @Test
    fun typingInTheSearchFieldInvokesTheQueryCallback() {
        val query = mutableStateOf("")
        val actions = ChatListActions(onSearchQueryChange = { query.value = it })
        rule.setContent {
            ChatListContent(
                state = state().copy(query = query.value),
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = actions,
            )
        }
        rule.onNodeWithTag("search-field").assertExists()
        rule.onNodeWithTag("search-field").performTextInput("bug")
        rule.waitForIdle()
        assertEquals("bug", query.value)
        rule.onNodeWithContentDescription("Clear search").assertExists()
    }

    @Test
    fun searchResultsShowMatchKindsSnippetAndOpenTheChat() {
        val results = listOf(
            SearchResultItem(
                session = UiFixtures.session("sr1", "Bug report", updatedAt = 50),
                match = "content",
                snippet = "…login error on the phone…",
            ),
            SearchResultItem(
                session = UiFixtures.session("sr2", "Bug notes", updatedAt = 40),
                match = "title",
                snippet = "Bug notes",
            ),
        )
        var opened: String? = null
        setContent(
            state(query = "bug", search = SearchState(results = results, performed = true)),
            ChatListActions(onOpenSession = { opened = it.id }),
        )
        rule.onNodeWithText("Message match").assertExists()
        rule.onNodeWithText("Title match").assertExists()
        rule.onNodeWithText("…login error on the phone…").assertExists()
        rule.onNodeWithText("2 results").assertExists()
        rule.onNodeWithTag("search-results").performScrollToNode(hasTestTag("search-result-sr1"))
        rule.onNodeWithTag("search-result-sr1").performClick()
        assertEquals("sr1", opened)
    }

    @Test
    fun searchResultsLabelDshFieldTokensAndFallBackToRawUnknownValues() {
        val results = listOf(
            SearchResultItem(
                session = UiFixtures.session("f1", "Thinking hit", updatedAt = 50),
                match = "thinking",
                snippet = "…reasoned about the branch…",
            ),
            SearchResultItem(
                session = UiFixtures.session("f2", "Tool hit", updatedAt = 40),
                match = "tool-result",
                snippet = "…error from the tool…",
            ),
            SearchResultItem(
                session = UiFixtures.session("f3", "Prompt hit", updatedAt = 30),
                match = "prompt",
                snippet = "…asked about login…",
            ),
            SearchResultItem(
                session = UiFixtures.session("f4", "Future hit", updatedAt = 20),
                match = "future-field",
                snippet = "…future match…",
            ),
        )
        setContent(state(query = "x", search = SearchState(results = results, performed = true)))
        rule.onNodeWithTag("search-results").performScrollToNode(hasTestTag("search-result-f1"))
        rule.onNodeWithText("Thinking match").assertExists()
        rule.onNodeWithTag("search-results").performScrollToNode(hasTestTag("search-result-f2"))
        rule.onNodeWithText("Tool result match").assertExists()
        rule.onNodeWithTag("search-results").performScrollToNode(hasTestTag("search-result-f3"))
        rule.onNodeWithText("Message match").assertExists()
        rule.onNodeWithTag("search-results").performScrollToNode(hasTestTag("search-result-f4"))
        rule.onNodeWithText("future-field").assertExists()
    }

    @Test
    fun searchStatesRenderProgressErrorAndEmptyWithRetry() {
        val holder = mutableStateOf(state(query = "bug", search = SearchState(searching = true)))
        var retries = 0
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(onRetrySearch = { retries += 1 }),
            )
        }
        rule.onNodeWithText("Searching chats…").assertExists()

        holder.value = holder.value.copy(
            search = SearchState(performed = true, searching = false, error = "Not connected to Desk Host."),
        )
        rule.waitForIdle()
        rule.onNodeWithText("Search failed").assertExists()
        rule.onNodeWithText("Not connected to Desk Host.").assertExists()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)

        holder.value = holder.value.copy(
            search = SearchState(performed = true, searching = false, error = null),
        )
        rule.waitForIdle()
        rule.onNodeWithText("No chats match \"bug\"").assertExists()
    }

    @Test
    fun offlineStateShowsCachedChatsBannerAndRetry() {
        var reconnects = 0
        setContent(
            state(connection = ChatConnectionUi.Offline("The host refused the connection.")),
            ChatListActions(onReconnect = { reconnects += 1 }),
        )
        rule.onNodeWithText("Offline").assertExists()
        rule.onNodeWithText("Offline · showing saved chats").assertExists()
        rule.onNodeWithText("The host refused the connection.").assertExists()
        scrollToText("Regular chat")
        rule.onNodeWithText("Regular chat").assertExists()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, reconnects)
    }

    @Test
    fun offlineWithNoCachedChatsExplainsThereAreNoSavedChats() {
        setContent(
            state(
                sessions = emptyList(),
                connection = ChatConnectionUi.Offline("No route to host."),
                cachedAt = null,
            ),
        )
        rule.onNodeWithText("No saved chats yet").assertExists()
        rule.onNodeWithText("No chats yet").assertDoesNotExist()
        rule.onNodeWithText("Regular chat").assertDoesNotExist()
    }

    @Test
    fun onlineEmptyListExplainsChatsWillAppear() {
        setContent(state(sessions = emptyList(), cachedAt = null))
        rule.onNodeWithText("No chats yet").assertExists()
    }

    @Test
    fun newChatActionIsGatedByTheCreateCapability() {
        val holder = mutableStateOf(state(UiFixtures.full))
        var newChats = 0
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(onNewChat = { newChats += 1 }),
            )
        }
        rule.onNodeWithTag("new-chat-fab").assertExists()
        rule.onNodeWithTag("new-chat-fab").performClick()
        assertEquals(1, newChats)

        holder.value = state(UiFixtures.piLike.copy(create = false))
        rule.waitForIdle()
        rule.onNodeWithTag("new-chat-fab").assertDoesNotExist()
    }

    @Test
    fun noticeBannerCanBeDismissed() {
        var dismissed = 0
        setContent(
            state(notice = "Not supported yet: pinning chats."),
            ChatListActions(onDismissNotice = { dismissed += 1 }),
        )
        rule.onNodeWithText("Not supported yet: pinning chats.").assertExists()
        rule.onNodeWithText("Dismiss").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun authProblemShowsAttentionCardWithUpdatePinAndRetry() {
        var updates = 0
        var reconnects = 0
        setContent(
            state(connection = ChatConnectionUi.AuthProblem("That PIN was not accepted.")),
            ChatListActions(onUpdatePin = { updates += 1 }, onReconnect = { reconnects += 1 }),
        )
        rule.onNodeWithText("The host needs attention").assertExists()
        rule.onNodeWithText("That PIN was not accepted.").assertExists()
        rule.onNodeWithText("Update PIN").performClick()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, updates)
        assertEquals(1, reconnects)
    }

    @Test
    fun draftsAreShownOnTheirChatRow() {
        setContent(
            state(drafts = mapOf("b1" to "half typed message\nsecond line")),
        )
        scrollToTag("chat-row-b1")
        rule.onNodeWithText("Draft: half typed message", substring = true).assertExists()
    }

    @Test
    fun runningAndPendingIndicatorsAppearOnRows() {
        val running = UiFixtures.session("run1", "Running chat", updatedAt = 60, running = true)
        val waiting = UiFixtures.session("wait1", "Waiting chat", updatedAt = 55, pending = 2)
        setContent(state(sessions = listOf(running, waiting)))
        scrollToTag("chat-row-run1")
        rule.onNodeWithText("Working", substring = true).assertExists()
        scrollToTag("chat-row-wait1")
        rule.onNodeWithText("2 waiting", substring = true).assertExists()
    }

    @Test
    fun workingIndicatorDisappearsWhenTheRowSettles() {
        val running = UiFixtures.session("run1", "Running chat", updatedAt = 60, running = true)
        val holder = mutableStateOf(state(sessions = listOf(running)))
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(),
            )
        }
        scrollToTag("chat-row-run1")
        rule.onNodeWithText("Working", substring = true).assertExists()

        // A settled row (running=false) never shows Working.
        holder.value = state(sessions = listOf(running.copy(running = false)))
        rule.waitForIdle()
        rule.onNodeWithText("Working", substring = true).assertDoesNotExist()
    }

    @Test
    fun cachedFooterDistinguishesOnlineAndOffline() {
        val holder = mutableStateOf(state(connection = ChatConnectionUi.Online))
        rule.setContent {
            ChatListContent(
                state = holder.value,
                connectionName = "Desk Host",
                connectionSummary = "dsh · 192.168.1.20:3083",
                actions = ChatListActions(),
            )
        }
        scrollToTag("cached-at")
        assertTrue(rule.onAllNodes(hasText("Updated ", substring = true)).fetchSemanticsNodes().isNotEmpty())
        holder.value = state(connection = ChatConnectionUi.Offline("Host unreachable."))
        rule.waitForIdle()
        scrollToTag("cached-at")
        assertTrue(rule.onAllNodes(hasText("Saved ", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }
}
