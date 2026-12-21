package dev.agentlan.mobile.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.ui.theme.AgentLanTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the user bubble width and internal blank strip:
 * - the transcript's available width is the width of the transcript item area
 *   (screen width minus the normal 12dp transcript side margins);
 * - a long/wrapped user message grows to 17/20 (85%) of that available width,
 *   its text uses the full inner width with no reserved tick column, and the
 *   ticks stay at the bottom-right inside the green bubble;
 * - a short single-line message wraps its own text plus only the inline ticks,
 *   never padding out to 85% and never gaining an empty internal column;
 * - the same holds at multiple screen widths and at the Large text-size preset.
 */
@RunWith(AndroidJUnit4::class)
class UserBubbleLayoutUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun px(dp: Dp): Float = with(rule.density) { dp.toPx() }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private val longPrompt =
        "This is a long user message that must wrap across several lines at every tested transcript " +
            "width so the bubble reaches its full 17/20 maximum without any blank strip beside the text."

    private val shortPrompt = "Short note"

    private fun bubbleItems() = listOf(
        ChatFixtures.user(id = "long", text = longPrompt, createdAt = 1),
        ChatFixtures.user(id = "short", text = shortPrompt, createdAt = 2),
    )

    private fun assertLayoutAtCurrentWidth(widthLabel: String) {
        val transcript = bounds("chat-transcript")
        val item = bounds("item-long")
        // Normal side margins stay: the item area is the transcript width minus
        // the 12dp LazyColumn padding on each side.
        assertEquals(
            "$widthLabel item area must keep the normal 12dp side margins",
            transcript.width - px(24.dp),
            item.width,
            1.5f,
        )
        val maxBubble = item.width * 17f / 20f
        val longBubble = bounds("bubble-long")
        val shortBubble = bounds("bubble-short")

        // Long wrapped bubble grows to exactly 17/20 of the available width.
        assertEquals(
            "$widthLabel long bubble must use 17/20 of the available chat width",
            maxBubble,
            longBubble.width,
            2f,
        )
        // Right alignment and normal right screen margin are preserved.
        assertEquals(
            "$widthLabel long bubble right edge must stay at the transcript content edge",
            transcript.right - px(12.dp),
            longBubble.right,
            1.5f,
        )

        // No internal blank strip: the content area fills the bubble inside its
        // 14dp side padding, and the long text wraps at that full content width
        // (previously the text was narrowed by the ~25dp tick column).
        val longContent = bounds("bubble-content-long")
        val longText = bounds("bubble-text-long")
        assertEquals(
            "$widthLabel bubble content must fill the bubble minus its 28dp horizontal padding",
            longBubble.width - px(28.dp),
            longContent.width,
            1.5f,
        )
        assertEquals(
            "$widthLabel long text must wrap at the full content width (no reserved tick column)",
            longContent.width,
            longText.width,
            1.5f,
        )
        assertTrue(
            "$widthLabel long text content must be wide, not a tick-strip column: content=$longContent",
            longText.width > maxBubble * 0.5f,
        )

        // Both ticks remain inside the green bubble at its bottom-right.
        val ticks = bounds("ticks-long")
        assertTrue(
            "$widthLabel ticks must stay inside the long bubble: bubble=$longBubble ticks=$ticks",
            ticks.left >= longBubble.left && ticks.right <= longBubble.right &&
                ticks.top >= longBubble.top && ticks.bottom <= longBubble.bottom,
        )
        assertTrue(
            "$widthLabel ticks must stay at the bubble's right edge",
            ticks.right > longBubble.right - px(20.dp),
        )
        assertTrue(
            "$widthLabel ticks must stay at the bubble's bottom",
            ticks.bottom > longBubble.center.y,
        )

        // Short single-line message does not gain empty internal width: its
        // content is only text + 6dp gap + 19dp ticks, and its bubble is far
        // narrower than the 17/20 maximum.
        val shortContent = bounds("bubble-content-short")
        val shortText = bounds("bubble-text-short")
        val shortTicks = bounds("ticks-short")
        assertEquals(
            "$widthLabel short bubble content must tightly wrap text + gap + ticks",
            px(6.dp),
            shortContent.width - shortText.width - shortTicks.width,
            1.5f,
        )
        assertTrue(
            "$widthLabel short bubble must not pad out to 17/20: short=${shortBubble.width} max=$maxBubble",
            shortBubble.width < maxBubble * 0.75f,
        )
        assertEquals(
            "$widthLabel short bubble must be right-aligned",
            transcript.right - px(12.dp),
            shortBubble.right,
            1.5f,
        )
    }

    @Test
    fun longBubbleUses17Over20AndHasNoBlankStripAtMultipleScreenWidths() {
        val width = mutableStateOf(280.dp)
        rule.setContent {
            Box(
                modifier = Modifier
                    .width(width.value)
                    .fillMaxHeight(),
            ) {
                AgentLanTheme(themeMode = ThemeMode.LIGHT, textSize = TextSizePreset.SMALL) {
                    ChatContent(
                        state = ChatFixtures.state(items = bubbleItems()),
                        actions = ChatActions(),
                    )
                }
            }
        }
        rule.waitForIdle()

        for (screenWidth in listOf(280.dp, 320.dp, 360.dp)) {
            width.value = screenWidth
            rule.waitForIdle()
            assertLayoutAtCurrentWidth("${screenWidth.value.toInt()}dp")
        }
    }

    @Test
    fun largeTextSizeStillUses17Over20WrapsAndHasNoBlankStrip() {
        rule.setContent {
            Box(
                modifier = Modifier
                    .width(360.dp)
                    .fillMaxHeight(),
            ) {
                AgentLanTheme(themeMode = ThemeMode.DARK, textSize = TextSizePreset.LARGE) {
                    ChatContent(
                        state = ChatFixtures.state(items = bubbleItems()),
                        actions = ChatActions(),
                    )
                }
            }
        }
        rule.waitForIdle()

        assertLayoutAtCurrentWidth("large-text 360dp")

        val longText = bounds("bubble-text-long")
        assertTrue(
            "large-text long prompt must wrap to multiple lines: text=$longText",
            longText.height > px(50.dp),
        )
        // Ticks remain visible at the bottom-right and inside the bubble.
        rule.onNodeWithTag("ticks-long").assertExists()
        rule.onNodeWithTag("ticks-short").assertExists()
    }
}
