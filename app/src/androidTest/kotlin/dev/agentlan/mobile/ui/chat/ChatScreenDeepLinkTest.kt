package dev.agentlan.mobile.ui.chat

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.CachedTranscript
import dev.agentlan.mobile.data.OfflineCache
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.AgentLanHttp
import dev.agentlan.mobile.proto.SessionSummary
import dev.agentlan.mobile.session.HostConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Regression test for notification deep links targeting the chat that is already
 * open. The chat list only changes `focusInteractionId` in that case; the chat's
 * controller must stay initialized (cached transcript and pending queue visible)
 * instead of being recreated without running load/open.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenDeepLinkTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun changingFocusOnTheAlreadyOpenChatKeepsItInitialized() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = OfflineCache(File(context.cacheDir, "chat-deeplink-${System.nanoTime()}"))
        val connection = SavedConnection(id = "c1", name = "Desk Host", host = "192.168.0.20", port = 3083)
        runBlocking {
            cache.saveTranscript(
                CachedTranscript(
                    connectionId = "c1",
                    sessionId = "s1",
                    session = SessionSummary(id = "s1", title = "Fix login", createdAt = 1, updatedAt = 2),
                    items = listOf(
                        ChatFixtures.user(id = "u1", text = "typed earlier", createdAt = 10),
                        ChatFixtures.assistant(id = "a1", text = "cached reply", createdAt = 20),
                    ),
                    pendingInteractions = listOf(
                        ChatFixtures.interaction(id = "i1", prompt = "First"),
                        ChatFixtures.interaction(id = "i2", prompt = "Second"),
                    ),
                    savedAt = 1,
                ),
            )
        }
        // Never started: the runtime stays idle, so the chat is populated only from the cache.
        val runtime = HostConnection(
            connection = connection,
            pinProvider = { null },
            http = AgentLanHttp(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
        val focusInteractionId = mutableStateOf<String?>(null)
        rule.setContent {
            ChatScreen(
                runtime = runtime,
                connection = connection,
                sessionId = "s1",
                cache = cache,
                onBack = {},
                onUpdatePin = {},
                onReconnect = {},
                focusInteractionId = focusInteractionId.value,
            )
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("cached reply").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("top-waiting").assertTextEquals("2 waiting")
        rule.onNodeWithText("No saved messages yet").assertDoesNotExist()

        // A notification deep link for this same chat changes only the focused interaction.
        focusInteractionId.value = "i2"
        rule.waitForIdle()

        rule.onNodeWithText("cached reply").assertExists()
        rule.onNodeWithTag("top-waiting").assertTextEquals("2 waiting")
        rule.onNodeWithText("No saved messages yet").assertDoesNotExist()
    }
}
