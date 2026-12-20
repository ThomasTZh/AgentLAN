package dev.agentlan.mobile.ui

import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Rules that keep the soft keyboard closed when AgentLAN leaves and returns to
 * the foreground. The Compose UI tests cover the real focus/keyboard wiring;
 * these tests pin the lifecycle mapping and the system-level window flag.
 */
class KeyboardResumeGuardTest {

    private class RecordingGuard {
        val calls = mutableListOf<String>()
        val guard = KeyboardResumeGuard(
            clearFocus = { calls.add("clearFocus") },
            hideKeyboard = { calls.add("hideKeyboard") },
        )
    }

    @Test
    fun leavingAndReturningBothReleaseTextEntry() {
        val events = listOf(
            Lifecycle.Event.ON_START,
            Lifecycle.Event.ON_RESUME,
            Lifecycle.Event.ON_PAUSE,
            Lifecycle.Event.ON_STOP,
        )
        for (event in events) {
            val recorded = RecordingGuard()
            recorded.guard.onLifecycleEvent(event)
            assertEquals(
                "$event must clear focus before hiding the IME",
                listOf("clearFocus", "hideKeyboard"),
                recorded.calls,
            )
        }
    }

    @Test
    fun creationAndDestructionLeaveFocusAlone() {
        val events = listOf(
            Lifecycle.Event.ON_CREATE,
            Lifecycle.Event.ON_DESTROY,
            Lifecycle.Event.ON_ANY,
        )
        for (event in events) {
            val recorded = RecordingGuard()
            recorded.guard.onLifecycleEvent(event)
            assertEquals("$event must not touch focus", emptyList<String>(), recorded.calls)
        }
    }

    @Test
    fun policyOnlyMatchesForegroundTransitions() {
        assertTrue(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_START))
        assertTrue(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_RESUME))
        assertTrue(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_PAUSE))
        assertTrue(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_STOP))
        assertFalse(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_CREATE))
        assertFalse(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_DESTROY))
        assertFalse(KeyboardResumePolicy.releasesTextEntry(Lifecycle.Event.ON_ANY))
    }

    @Test
    fun mainActivityHidesTheKeyboardWheneverItsWindowGainsFocus() {
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.isFile }
            ?: error("AndroidManifest.xml not found from ${File(".").absolutePath}")
        val activity = Regex("""<activity[\s\S]*?android:name="\.MainActivity"[\s\S]*?>""")
            .find(manifest.readText())
            ?.value
            ?: error("MainActivity was not found in ${manifest.path}")
        assertTrue(
            "The main window must ask the system to keep the IME hidden when it gains focus: $activity",
            activity.contains("stateAlwaysHidden"),
        )
        assertTrue(
            "The keyboard still resizes the chat layout: $activity",
            activity.contains("adjustResize"),
        )
    }
}
