package dev.agentlan.mobile.ui.sandbox

import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.SandboxPreset
import dev.agentlan.mobile.proto.SandboxPolicy
import dev.agentlan.mobile.session.ConnectionPhase

/** Which read-only sandbox state the active host connection can show. */
enum class SandboxUiStatus {
    NO_CONNECTION,
    CONNECTING,
    OFFLINE,
    UNSUPPORTED,
    UNAVAILABLE,
    SUPPORTED,
}

/**
 * Read-only sandbox/permission policy display state for the active host.
 *
 * The host contract (docs/host-protocol.md 8.8) is display-only in v1.3:
 * `editable` is always false and there is no setter command, so this state
 * never exposes an edit action. Host ids and labels are rendered verbatim;
 * missing labels fall back to the host id.
 */
data class SandboxPolicyUi(
    val status: SandboxUiStatus = SandboxUiStatus.NO_CONNECTION,
    val connectionName: String? = null,
    val policy: SandboxPolicy? = null,
    val message: String? = null,
) {
    val isSupported: Boolean get() = status == SandboxUiStatus.SUPPORTED && policy != null

    val modeText: String
        get() = labelOrId(policy?.modeLabel, policy?.mode).orEmpty()

    val approvalText: String?
        get() = labelOrId(policy?.approvalLabel, policy?.approval)

    val presetText: String?
        get() = labelOrId(policy?.presetLabel, policy?.preset)

    val workspaceRoot: String?
        get() = policy?.workspaceRoot?.takeIf { it.isNotBlank() }

    val presets: List<SandboxPreset>
        get() = policy?.presets.orEmpty()

    /** The host claims policy editing is possible, but AgentLAN has no setter. */
    val hostReportsEditable: Boolean
        get() = policy?.editable == true

    companion object {
        /** Maps the active connection phase to the read-only display state. */
        fun from(connectionName: String?, phase: ConnectionPhase?): SandboxPolicyUi {
            val name = connectionName?.takeIf { it.isNotBlank() }
            if (name == null && phase == null) {
                return SandboxPolicyUi(
                    status = SandboxUiStatus.NO_CONNECTION,
                    message = "Connect to a host to see its sandbox permissions.",
                )
            }
            return when (phase) {
                is ConnectionPhase.Online -> fromOnline(name, phase.hello)
                is ConnectionPhase.Offline -> SandboxPolicyUi(
                    status = SandboxUiStatus.OFFLINE,
                    connectionName = name,
                    message = "Reconnect to the host to see its sandbox permissions.",
                )
                is ConnectionPhase.AuthProblem -> SandboxPolicyUi(
                    status = SandboxUiStatus.UNAVAILABLE,
                    connectionName = name,
                    message = "Update the PIN and reconnect to see the host's sandbox permissions.",
                )
                is ConnectionPhase.Unsupported -> SandboxPolicyUi(
                    status = SandboxUiStatus.UNSUPPORTED,
                    connectionName = name,
                    message = "This host is not supported yet, so its sandbox permissions cannot be shown.",
                )
                is ConnectionPhase.Incompatible -> SandboxPolicyUi(
                    status = SandboxUiStatus.UNAVAILABLE,
                    connectionName = name,
                    message = "This host needs a newer protocol before its sandbox permissions can be shown.",
                )
                is ConnectionPhase.Connecting,
                is ConnectionPhase.Authenticating,
                is ConnectionPhase.Idle,
                null -> SandboxPolicyUi(
                    status = SandboxUiStatus.CONNECTING,
                    connectionName = name,
                    message = "Connect to the host to see its sandbox permissions.",
                )
            }
        }

        private fun fromOnline(name: String?, hello: HelloMessage): SandboxPolicyUi {
            // Always gate on the capability: a host without sandboxPolicy must not
            // have a policy object invented or shown from stale data.
            if (!hello.capabilities.sandboxPolicy) {
                return SandboxPolicyUi(
                    status = SandboxUiStatus.UNSUPPORTED,
                    connectionName = name,
                    message = "This host does not report sandbox permissions.",
                )
            }
            val policy = hello.sandbox
            if (policy == null || policy.mode.isBlank()) {
                return SandboxPolicyUi(
                    status = SandboxUiStatus.UNAVAILABLE,
                    connectionName = name,
                    message = "The host reports sandbox support but did not send its current policy.",
                )
            }
            return SandboxPolicyUi(
                status = SandboxUiStatus.SUPPORTED,
                connectionName = name,
                policy = policy,
                message = "Host default for new chats.",
            )
        }

        private fun labelOrId(label: String?, id: String?): String? =
            label?.takeIf { it.isNotBlank() } ?: id?.takeIf { it.isNotBlank() }
    }
}
