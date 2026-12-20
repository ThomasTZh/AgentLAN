package dev.agentlan.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Lifecycle changes that release text-entry focus so the soft keyboard can
 * never reopen by itself.
 *
 * AgentLAN raises the keyboard only when the user taps a text field. Android
 * otherwise re-shows the keyboard when a window whose text editor still has
 * focus returns to the foreground, and restores focus when a screen is
 * recreated. Leaving the foreground (ON_PAUSE / ON_STOP) and coming back
 * (ON_START / ON_RESUME, including the first resume of a recreated activity)
 * therefore clear focus and hide the IME. The draft and the edit target live
 * in the chat controller, not in focus state, so they survive untouched; the
 * next tap on the composer focuses it again and opens the keyboard as usual.
 */
object KeyboardResumePolicy {
    fun releasesTextEntry(event: Lifecycle.Event): Boolean = when (event) {
        Lifecycle.Event.ON_START,
        Lifecycle.Event.ON_RESUME,
        Lifecycle.Event.ON_PAUSE,
        Lifecycle.Event.ON_STOP,
        -> true
        else -> false
    }
}

/**
 * Applies [KeyboardResumePolicy] to one Compose window's focus and keyboard
 * controllers. Separate from the composable so the event handling is unit
 * tested without Compose.
 */
class KeyboardResumeGuard(
    private val clearFocus: () -> Unit,
    private val hideKeyboard: () -> Unit,
) {
    fun onLifecycleEvent(event: Lifecycle.Event) {
        if (KeyboardResumePolicy.releasesTextEntry(event)) {
            clearFocus()
            hideKeyboard()
        }
    }
}

/**
 * Keep the soft keyboard closed when this composition's window returns to the
 * foreground. Place it at the root of every Compose window that can hold text
 * focus: the app root (chat list search, chat composer, connection screen) and
 * the content of dialog/sheet windows, which have their own focus owner and
 * soft-input mode.
 */
@Composable
fun KeepKeyboardClosedOnResume() {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val guard = remember(focusManager, keyboardController) {
        KeyboardResumeGuard(
            clearFocus = { focusManager.clearFocus(force = true) },
            hideKeyboard = { keyboardController?.hide() },
        )
    }
    DisposableEffect(lifecycleOwner, guard) {
        val observer = LifecycleEventObserver { _, event -> guard.onLifecycleEvent(event) }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}
