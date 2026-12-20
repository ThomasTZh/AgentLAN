package dev.agentlan.mobile.ui.settings

import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.proto.SandboxPolicy
import dev.agentlan.mobile.proto.SandboxPreset
import dev.agentlan.mobile.ui.sandbox.SandboxPolicyUi
import dev.agentlan.mobile.ui.sandbox.SandboxUiStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the read-only sandbox-permission section in Settings:
 * supported host policies show the host's own labels verbatim, unsupported and
 * unavailable hosts show clear states, and no edit control is offered.
 */
@RunWith(AndroidJUnit4::class)
class SandboxPolicyContentTest {

    @get:Rule
    val rule = createComposeRule()

    private val dshPolicy = SandboxPolicy(
        mode = "workspace-write",
        modeLabel = "Workspace Write",
        workspaceRoot = "/home/me",
        approval = "ask",
        approvalLabel = "Ask when approval is needed",
        preset = "workspace-write",
        presetLabel = "Workspace Write",
        presets = listOf(
            SandboxPreset("read-only", "Read Only"),
            SandboxPreset("workspace-write", "Workspace Write"),
            SandboxPreset("custom", "Custom"),
        ),
        editable = false,
    )

    private fun setContent(sandboxPolicy: SandboxPolicyUi) {
        rule.setContent {
            SettingsContent(
                state = SettingsUiState(
                    connections = listOf(
                        SavedConnection(
                            id = "c1",
                            name = "Desk DSH",
                            host = "192.168.1.20",
                            port = 3083,
                            harness = "dsh",
                            hostName = "Desk DSH",
                            pinSaved = true,
                        ),
                    ),
                    alertsSummary = "Background alerts are running for 1 connection.",
                    sandboxPolicy = sandboxPolicy,
                ),
                actions = SettingsActions(),
            )
        }
    }

    @Test
    fun supportedHostShowsItsPolicyVerbatimAndReadOnly() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.SUPPORTED,
                connectionName = "Desk DSH",
                policy = dshPolicy,
                message = "Host default for new chats.",
            ),
        )
        rule.onNodeWithTag("sandbox-connection")
            .performScrollTo()
            .assertTextEquals("Host default for new chats on Desk DSH")
        rule.onNodeWithTag("sandbox-policy-card").assertExists()
        rule.onNodeWithTag("sandbox-mode").assertTextEquals("Workspace Write")
        rule.onNodeWithTag("sandbox-approval").assertTextEquals("Ask when approval is needed")
        rule.onNodeWithTag("sandbox-preset").assertTextEquals("Workspace Write")
        rule.onNodeWithTag("sandbox-root").assertTextEquals("/home/me")
        rule.onNodeWithTag("sandbox-readonly").assertTextContains("Read-only", substring = true)
        rule.onNodeWithTag("sandbox-policy").assertHasNoClickAction()
        rule.onNodeWithTag("sandbox-edit").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-save").assertDoesNotExist()
    }

    @Test
    fun missingLabelsFallBackToHostIdsAndOptionalRowsDisappear() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.SUPPORTED,
                connectionName = "Desk DSH",
                policy = SandboxPolicy(mode = "read-only", modeLabel = null, editable = false),
                message = "Host default for new chats.",
            ),
        )
        rule.onNodeWithTag("sandbox-mode").performScrollTo().assertTextEquals("read-only")
        rule.onNodeWithTag("sandbox-approval").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-preset").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-root").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-readonly").assertTextContains("Read-only", substring = true)
    }

    @Test
    fun hostReportingEditableStillOffersNoEditControl() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.SUPPORTED,
                connectionName = "Desk DSH",
                policy = dshPolicy.copy(editable = true),
                message = "Host default for new chats.",
            ),
        )
        rule.onNodeWithTag("sandbox-readonly")
            .performScrollTo()
            .assertTextEquals(
                "Read-only in AgentLAN. The host reports this policy as editable, but AgentLAN does not provide sandbox editing.",
            )
        rule.onNodeWithTag("sandbox-policy").assertHasNoClickAction()
        rule.onNodeWithTag("sandbox-edit").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-save").assertDoesNotExist()
    }

    @Test
    fun piLikeUnsupportedHostShowsAClearUnsupportedState() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.UNSUPPORTED,
                connectionName = "Desk Pi",
                message = "This host does not report sandbox permissions.",
            ),
        )
        rule.onNodeWithTag("sandbox-status")
            .performScrollTo()
            .assertTextEquals("Not supported by this host")
        rule.onNodeWithTag("sandbox-connection").assertTextEquals("Host: Desk Pi")
        rule.onNodeWithTag("sandbox-detail")
            .assertTextEquals("This host does not report sandbox permissions.")
        rule.onNodeWithTag("sandbox-policy-card").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-mode").assertDoesNotExist()
        rule.onNodeWithTag("sandbox-readonly").assertDoesNotExist()
    }

    @Test
    fun capabilityTrueWithoutPolicyShowsAnUnavailableState() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.UNAVAILABLE,
                connectionName = "Desk DSH",
                message = "The host reports sandbox support but did not send its current policy.",
            ),
        )
        rule.onNodeWithTag("sandbox-status")
            .performScrollTo()
            .assertTextEquals("Sandbox permissions unavailable")
        rule.onNodeWithTag("sandbox-detail")
            .assertTextEquals("The host reports sandbox support but did not send its current policy.")
        rule.onNodeWithTag("sandbox-policy-card").assertDoesNotExist()
    }

    @Test
    fun offlineAndNoConnectionStatesAreExplicit() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.OFFLINE,
                connectionName = "Desk DSH",
                message = "Reconnect to the host to see its sandbox permissions.",
            ),
        )
        rule.onNodeWithTag("sandbox-status")
            .performScrollTo()
            .assertTextEquals("Sandbox permissions unavailable offline")
        rule.onNodeWithTag("sandbox-detail")
            .assertTextEquals("Reconnect to the host to see its sandbox permissions.")
    }

    @Test
    fun noActiveConnectionShowsTheConnectPrompt() {
        setContent(
            SandboxPolicyUi(
                status = SandboxUiStatus.NO_CONNECTION,
                message = "Connect to a host to see its sandbox permissions.",
            ),
        )
        rule.onNodeWithTag("sandbox-status")
            .performScrollTo()
            .assertTextEquals("No active host connection")
        rule.onNodeWithTag("sandbox-detail")
            .assertTextEquals("Connect to a host to see its sandbox permissions.")
        rule.onNodeWithTag("sandbox-policy-card").assertDoesNotExist()
    }
}
