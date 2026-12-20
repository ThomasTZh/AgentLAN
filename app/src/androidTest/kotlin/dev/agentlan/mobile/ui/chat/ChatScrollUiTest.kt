package dev.agentlan.mobile.ui.chat

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.proto.TranscriptItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the ChatGPT/Gemini-style transcript scrolling:
 * - a chat opens at the bottom;
 * - new and streamed updates keep a bottom-pinned chat pinned and visible;
 * - incoming updates while scrolled up neither move the viewed content nor
 *   jump to the bottom, and show Jump to latest only with unseen new content;
 * - tapping Jump to latest or sending a prompt returns to the latest;
 * - returning to the bottom manually acknowledges new content and hides the
 *   control;
 * - reconnect history replacement keeps the viewed position or stays pinned.
 */
@RunWith(AndroidJUnit4::class)
class ChatScrollUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun notices(start: Int, count: Int): List<TranscriptItem> =
        (start until start + count).map { index ->
            ChatFixtures.notice(
                id = "n$index",
                text = "Notice $index. Transcript content for scroll behaviour checks.",
                createdAt = index.toLong(),
            )
        }

    private fun scrollTo(tag: String) {
        rule.onNodeWithTag("chat-transcript").performScrollToNode(hasTestTag(tag))
        rule.waitForIdle()
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertBoundsUnchanged(before: Rect, after: Rect) {
        assertEquals("left must not move", before.left, after.left, 0.5f)
        assertEquals("top must not move", before.top, after.top, 0.5f)
        assertEquals("right must not move", before.right, after.right, 0.5f)
        assertEquals("bottom must not move", before.bottom, after.bottom, 0.5f)
    }

    @Test
    fun openingAChatStartsAtTheBottom() {
        rule.setContent {
            ChatContent(
                state = ChatFixtures.state(items = notices(1, 30)),
                actions = ChatActions(),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("item-n1").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun chatLoadedAfterAnEmptyStateStartsAtTheBottom() {
        val holder = mutableStateOf(ChatFixtures.state(items = emptyList(), loading = true))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        holder.value = ChatFixtures.state(items = notices(1, 30))
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun newAndStreamedUpdatesKeepAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()

        // A new item appends while the reader is at the bottom.
        val withNew = initial + ChatFixtures.notice(id = "n31", text = "Newest update", createdAt = 31)
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // The newest item grows while streaming; the bottom stays pinned.
        val streamed = withNew.dropLast(1) + ChatFixtures.notice(
            id = "n31",
            text = "Newest update " + "streamed line ".repeat(30),
            createdAt = 31,
        )
        holder.value = ChatFixtures.state(items = streamed)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun incomingUpdatesDoNotMoveScrolledUpContentAndShowJumpToLatest() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        // Scrolled up without new content: the control stays hidden.
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
        val before = bounds("item-n10")

        val withNew = initial + ChatFixtures.notice(
            id = "n31",
            text = "Update while reading an older message",
            createdAt = 31,
        )
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-n31").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        rule.onNodeWithTag("jump-to-latest").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun streamedUpdateToTheNewestItemWhileScrolledUpDoesNotMoveTheView() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        val streamed = initial.dropLast(1) + ChatFixtures.notice(
            id = "n30",
            text = "Notice 30. " + "more streamed text ".repeat(30),
            createdAt = 30,
        )
        holder.value = ChatFixtures.state(items = streamed)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun returningToTheBottomAcknowledgesNewContentAndHidesTheControl() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val withNew = initial + ChatFixtures.notice(id = "n31", text = "Arrived while scrolled up", createdAt = 31)
        holder.value = ChatFixtures.state(items = withNew)
        rule.waitForIdle()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()

        // Scrolling back to the bottom acknowledges the new content.
        scrollTo("item-n31")
        rule.onNodeWithTag("item-n31").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // Scrolling up again without another update keeps the control hidden.
        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun acceptedPromptFromScrolledUpJumpsToLatestBeforeTheNewItemArrives() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        // The controller increments promptSubmitCount when the host accepts a
        // prompt, before the host echoes the new user item.
        holder.value = holder.value.copy(promptSubmitCount = 1)
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun sendingWhileScrolledUpJumpsToLatestAndKeepsTheNewMessageVisible() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(
            ChatFixtures.state(
                items = initial,
                composer = ComposerState(text = "send from scrolled up", draftLoaded = true),
            ),
        )
        val actions = ChatActions(
            onSend = {
                val current = holder.value
                val sent = ChatFixtures.user(id = "sent-1", text = "send from scrolled up", createdAt = 100)
                holder.value = current.copy(
                    items = current.items + sent,
                    composer = current.composer.copy(text = "", draftLoaded = true),
                    promptSubmitCount = current.promptSubmitCount + 1,
                )
            },
        )
        rule.setContent { ChatContent(state = holder.value, actions = actions) }
        rule.waitForIdle()

        scrollTo("item-n10")
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
        rule.onNodeWithTag("send-button").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("item-sent-1").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun reconnectHistoryReplacementKeepsAScrolledUpPositionAndShowsJumpToLatest() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")

        // A reconnect replaces the transcript with the same history plus newer
        // messages that arrived while the reader was scrolled up.
        val reconnected = initial + notices(31, 2)
        holder.value = ChatFixtures.state(items = reconnected)
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-n32").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun reconnectHistoryReplacementKeepsAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        val reconnected = initial + notices(31, 5)
        holder.value = ChatFixtures.state(items = reconnected)
        rule.waitForIdle()

        rule.onNodeWithTag("item-n35").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun aBurstOfUpdatesKeepsAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        // Several host updates land between frames, like a burst of tool/run
        // events while the reader sits at the bottom.
        var items = initial
        repeat(8) { offset ->
            val index = 31 + offset
            items = items + ChatFixtures.notice(id = "n$index", text = "Burst update $index", createdAt = index.toLong())
            holder.value = ChatFixtures.state(items = items)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("item-n38").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun aBurstOfUpdatesWhileScrolledUpDoesNotMoveTheView() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent { ChatContent(state = holder.value, actions = ChatActions()) }
        rule.waitForIdle()

        scrollTo("item-n10")
        val before = bounds("item-n10")
        var items = initial
        repeat(8) { offset ->
            val index = 31 + offset
            items = items + ChatFixtures.notice(id = "n$index", text = "Burst update $index", createdAt = index.toLong())
            holder.value = ChatFixtures.state(items = items)
        }
        rule.waitForIdle()

        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("item-n38").assertDoesNotExist()
        rule.onNodeWithTag("jump-to-latest").assertIsDisplayed()
    }

    @Test
    fun updatesArrivingOnConsecutiveFramesKeepAnAtBottomChatPinned() {
        val initial = notices(1, 30)
        val holder = mutableStateOf(ChatFixtures.state(items = initial))
        rule.setContent {
            ChatContent(state = holder.value, actions = ChatActions())
            LaunchedEffect(Unit) {
                var items = initial
                repeat(10) { offset ->
                    withFrameNanos { }
                    val index = 31 + offset
                    items = items + ChatFixtures.notice(
                        id = "n$index",
                        text = "Frame update $index",
                        createdAt = index.toLong(),
                    )
                    holder.value = ChatFixtures.state(items = items)
                }
            }
        }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithTag("item-n40").fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n40").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }

    @Test
    fun configurationChangeKeepsBottomPinnedAndScrolledUpPosition() {
        val holder = mutableStateOf(ChatFixtures.state(items = notices(1, 30)))
        val config = mutableStateOf(
            Configuration().apply {
                orientation = Configuration.ORIENTATION_PORTRAIT
                screenWidthDp = 400
                screenHeightDp = 800
            },
        )
        val viewportHeight = mutableStateOf(640.dp)
        rule.setContent {
            CompositionLocalProvider(LocalConfiguration provides config.value) {
                Box(modifier = Modifier.height(viewportHeight.value)) {
                    ChatContent(state = holder.value, actions = ChatActions())
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()

        // A rotate-like configuration change: shorter viewport, landscape metrics.
        config.value = Configuration(config.value).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
            screenWidthDp = 800
            screenHeightDp = 400
        }
        viewportHeight.value = 380.dp
        rule.waitForIdle()
        rule.onNodeWithTag("item-n30").assertIsDisplayed()
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()

        scrollTo("item-n10")
        val before = bounds("item-n10")

        // Rotating back while scrolled up does not move the viewed content and
        // does not show Jump to latest (there is no new content).
        config.value = Configuration(config.value).apply {
            orientation = Configuration.ORIENTATION_PORTRAIT
            screenWidthDp = 400
            screenHeightDp = 800
        }
        viewportHeight.value = 640.dp
        rule.waitForIdle()
        assertBoundsUnchanged(before, bounds("item-n10"))
        rule.onNodeWithTag("jump-to-latest").assertDoesNotExist()
    }
}
