package dev.agentlan.mobile.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.ui.sandbox.SandboxPolicyUi
import dev.agentlan.mobile.ui.sandbox.SandboxUiStatus

/**
 * Read-only display of the active host's sandbox/permission policy. Supported
 * hosts show the host's own labels for the mode, approval, preset and
 * workspace root; unsupported, unavailable, offline and connecting states show
 * a clear status instead of inventing a policy. There is no edit affordance:
 * v1.3 exposes display only and no host advertises a setter.
 */
@Composable
fun SandboxPolicyContent(
    ui: SandboxPolicyUi,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sandbox-policy"),
    ) {
        if (ui.isSupported) {
            val name = ui.connectionName?.takeIf { it.isNotBlank() }
            Text(
                text = if (name != null) {
                    "Host default for new chats on $name"
                } else {
                    "Host default for new chats"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("sandbox-connection"),
            )
            Spacer(Modifier.height(6.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sandbox-policy-card"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SandboxPolicyRow(label = "Mode", value = ui.modeText, tag = "sandbox-mode")
                    ui.approvalText?.let { approval ->
                        SandboxPolicyRow(label = "Approval", value = approval, tag = "sandbox-approval")
                    }
                    ui.presetText?.let { preset ->
                        SandboxPolicyRow(label = "Preset", value = preset, tag = "sandbox-preset")
                    }
                    ui.workspaceRoot?.let { root ->
                        SandboxPolicyRow(label = "Workspace root", value = root, tag = "sandbox-root")
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (ui.hostReportsEditable) {
                    "Read-only in AgentLAN. The host reports this policy as editable, but AgentLAN does not provide sandbox editing."
                } else {
                    "Read-only. Sandbox permissions are controlled by the host."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("sandbox-readonly"),
            )
        } else {
            ui.connectionName?.takeIf { it.isNotBlank() }?.let { name ->
                Text(
                    text = "Host: $name",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("sandbox-connection"),
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                text = statusTitle(ui.status),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("sandbox-status"),
            )
            ui.message?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("sandbox-detail"),
                )
            }
        }
    }
}

@Composable
private fun SandboxPolicyRow(label: String, value: String, tag: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(108.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .testTag(tag),
        )
    }
}

private fun statusTitle(status: SandboxUiStatus): String = when (status) {
    SandboxUiStatus.SUPPORTED -> "Sandbox permissions"
    SandboxUiStatus.UNSUPPORTED -> "Not supported by this host"
    SandboxUiStatus.UNAVAILABLE -> "Sandbox permissions unavailable"
    SandboxUiStatus.OFFLINE -> "Sandbox permissions unavailable offline"
    SandboxUiStatus.CONNECTING -> "Connect to see sandbox permissions"
    SandboxUiStatus.NO_CONNECTION -> "No active host connection"
}
