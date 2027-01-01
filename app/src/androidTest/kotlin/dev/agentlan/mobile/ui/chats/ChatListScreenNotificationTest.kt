package dev.agentlan.mobile.ui.chats

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.alerts.ChatDeepLink
import dev.agentlan.mobile.data.CachedTranscript
import dev.agentlan.mobile.data.ConnectionsFile
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.session.HostConnection
import dev.agentlan.mobile.ui.UiFixtures
import dev.agentlan.mobile.ui.chat.ChatFixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Compose wiring tests for auto-dismissing a viewed chat's notifications:
 * opening a chat from the chat list and opening one through a notification
 * deep link both report exactly that connection/chat as viewed (which in the
 * app calls `AppGraph.chatViewed`), while the other chat is never reported.
 */
@RunWith(AndroidJUnit4::class)
class ChatListScreenNotificationTest {

    @get:Rule
    val rule = createComposeRule()

    private val connection = SavedConnection(
        id = "c1",
        name = "Desk Host",
        host = "192.168.0.20",
        port = 3083,
    )
    private val connections = ConnectionsFile(activeId = "c1", connections = listOf(connection))

    private fun cacheWithSessions(context: Context): OfflineCache {
        val cache = OfflineCache(File(context.cacheDir, "chat-list-notify-${System.nanoTime()}"))
        val sessions = listOf(
            SessionSummary(id = "s1", title = "Fix login", createdAt = 1, updatedAt = 3),
            SessionSummary(id = "s2", title = "Release notes", createdAt = 1, updatedAt = 2),
        )
        runBlocking {
            cache.saveSessionList(
                connectionId = "c1",
                sessions = sessions,
                capabilities = UiFixtures.piLike,
            )
            // Cached transcripts let the opened chat render offline (idle runtime).
            for (session in sessions) {
                cache.saveTranscript(
                    CachedTranscript(
                        connectionId = "c1",
                        sessionId = session.id,
                        session = session,
                        items = listOf(
                            ChatFixtures.user(id = "u-${session.id}", text = "Question in ${session.title}"),
                            ChatFixtures.assistant(id = "a-${session.id}", text = "Reply in ${session.title}"),
                        ),
                        savedAt = 1,
                    ),
                )
            }
        }
        return cache
    }

    // Never started: the runtime stays idle, so the list and chat use the cache
    // only and no host is needed for the navigation wiring.
    private fun idleRuntime(): HostConnection = HostConnection(
        connection = connection,
        pinProvider = { null },
        http = AgentLanHttp(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    @Test
    fun openingAChatFromTheListMarksOnlyThatChatAsViewed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = cacheWithSessions(context)
        val runtime = idleRuntime()
        val viewed = mutableListOf<Pair<String, String>>()
        val left = mutableListOf<Pair<String, String>>()
        rule.setContent {
            ChatListScreen(
                runtime = runtime,
                connection = connection,
                connections = connections,
                cache = cache,
                onSwitchConnection = {},
                onEditConnection = {},
                onRemoveConnection = {},
                onAddConnection = {},
                onReconnect = {},
                onChatViewed = { connectionId, sessionId -> viewed.add(connectionId to sessionId) },
                onChatLeft = { connectionId, sessionId -> left.add(connectionId to sessionId) },
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("chat-row-s1").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("chat-row-s1").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { viewed.isNotEmpty() }
        assertEquals(listOf("c1" to "s1"), viewed)
        assertTrue(viewed.none { it.second == "s2" })
        assertTrue(left.isEmpty())
    }

    @Test
    fun openingAChatFromADeepLinkMarksOnlyThatChatAsViewed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = cacheWithSessions(context)
        val runtime = idleRuntime()
        val viewed = mutableListOf<Pair<String, String>>()
        val left = mutableListOf<Pair<String, String>>()
        val deepLink = mutableStateOf<ChatDeepLink?>(ChatDeepLink("c1", "s2", "i7"))
        var consumed = 0
        rule.setContent {
            ChatListScreen(
                runtime = runtime,
                connection = connection,
                connections = connections,
                cache = cache,
                onSwitchConnection = {},
                onEditConnection = {},
                onRemoveConnection = {},
                onAddConnection = {},
                onReconnect = {},
                deepLink = deepLink.value,
                onDeepLinkConsumed = {
                    consumed += 1
                    deepLink.value = null
                },
                onChatViewed = { connectionId, sessionId -> viewed.add(connectionId to sessionId) },
                onChatLeft = { connectionId, sessionId -> left.add(connectionId to sessionId) },
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            viewed.any { it == ("c1" to "s2") }
        }
        assertTrue(consumed >= 1)
        assertTrue(viewed.none { it.second == "s1" })
        assertTrue(left.isEmpty())
    }

    @Test
    fun connectionsSheetHasNoThemeControlAndStillOpensSettings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = cacheWithSessions(context)
        val runtime = idleRuntime()
        var settingsOpened = 0
        rule.setContent {
            ChatListScreen(
                runtime = runtime,
                connection = connection,
                connections = connections,
                cache = cache,
                onSwitchConnection = {},
                onEditConnection = {},
                onRemoveConnection = {},
                onAddConnection = {},
                onReconnect = {},
                onOpenSettings = { settingsOpened += 1 },
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("chat-row-s1").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("connection-chip").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Connections").assertExists()
        rule.onAllNodesWithText("Theme").assertCountEquals(0)
        for (wire in listOf("system", "light", "dark")) {
            rule.onAllNodesWithTag("theme-$wire").assertCountEquals(0)
        }
        rule.onNodeWithTag("open-settings").assertExists().performClick()
        rule.waitForIdle()
        assertEquals(1, settingsOpened)
    }
}
