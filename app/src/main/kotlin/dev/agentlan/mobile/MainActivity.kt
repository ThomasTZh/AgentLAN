package dev.agentlan.mobile

import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import dev.agentlan.mobile.service.DeepLinkIntents
import dev.agentlan.mobile.ui.AppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TaskCloser.attach(this)
        if (savedInstanceState == null) routeDeepLink(intent)
        enableEdgeToEdge()
        setContent { AgentLanRoot() }
    }

    /**
     * The window regaining focus (returning from another app, closing a system
     * overlay or dismissing a dialog window) must not reopen the keyboard on a
     * text field that still had focus. Release the focused editor and hide the
     * IME here as the system-level guard next to the manifest's
     * `stateAlwaysHidden` and the Compose focus guard. Nothing is cleared from
     * the text itself: the chat draft and edit target stay in the controller,
     * and the next tap on the composer focuses it and opens the keyboard.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        runCatching { window.decorView.findFocus()?.clearFocus() }
        runCatching {
            window.decorView.windowToken?.let { token ->
                getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(token, 0)
            }
        }
    }

    /**
     * Back from the root screen (and any other user-initiated finish) is
     * ordinary leaving, not a stop: child BackHandlers (chat, sheets, settings,
     * workspace picker) consume their own Back events first, and only the
     * dispatcher fallback reaches [finish]. Mark that finish so
     * [dev.agentlan.mobile.service.AlertService.onTaskRemoved] keeps the alert
     * service and watchers running; a Recents swipe finishes the task without
     * this mark and is a complete stop.
     */
    override fun finish() {
        TaskCloser.markBackFinish()
        super.finish()
    }

    override fun onDestroy() {
        TaskCloser.detach(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeDeepLink(intent)
    }

    /**
     * Alert notifications launch this activity with a chat deep link. The link
     * is handed to AppRoot through AppGraph; the intent is cleared afterwards so
     * a later activity recreation does not reopen the same chat.
     */
    private fun routeDeepLink(intent: Intent?) {
        val link = DeepLinkIntents.fromIntent(intent) ?: return
        (application as AgentLanApp).graph.deepLink.value = link
        DeepLinkIntents.clear(intent)
    }

    /**
     * The app root applies AgentLanTheme (scheme, inherited content colour and
     * background). Do not wrap it in a Material 3 Surface here: anything
     * composed outside the theme resolves against the baseline light scheme,
     * which would provide the wrong content colour for the dark theme. The
     * launch window background comes from the theme resources instead.
     */
    @Composable
    private fun AgentLanRoot() {
        val graph = (application as AgentLanApp).graph
        AppRoot(graph)
    }
}
