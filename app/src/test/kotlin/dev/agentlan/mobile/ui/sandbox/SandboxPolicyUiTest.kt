package dev.agentlan.mobile.ui.sandbox

import dev.agentlan.mobile.proto.Capabilities
import dev.agentlan.mobile.proto.HelloMessage
import dev.agentlan.mobile.proto.HostInfo
import dev.agentlan.mobile.proto.SandboxPolicy
import dev.agentlan.mobile.proto.SandboxPreset
import dev.agentlan.mobile.session.ConnectionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Read-only sandbox display mapping: a supported host shows its own policy
 * verbatim, Pi-like hosts without the capability show a clear unsupported
 * state, and a capability-true host without a policy shows unavailable instead
 * of an invented policy.
 */
class SandboxPolicyUiTest {

    private val hostInfo = HostInfo()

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

    private fun dshHello(sandbox: SandboxPolicy? = dshPolicy, enabled: Boolean = true) = HelloMessage(
        protocol = 1,
        harness = "dsh",
        name = "Desk DSH",
        capabilities = Capabilities(sandboxPolicy = enabled, modelPicker = true, thinkingPicker = true),
        sandbox = sandbox,
    )

    private fun online(hello: HelloMessage) = ConnectionPhase.Online(hello, hostInfo)

    @Test
    fun supportedDshHostShowsTheHostPolicyVerbatim() {
        val ui = SandboxPolicyUi.from("Desk DSH", online(dshHello()))
        assertEquals(SandboxUiStatus.SUPPORTED, ui.status)
        assertTrue(ui.isSupported)
        assertEquals("Desk DSH", ui.connectionName)
        assertEquals("Workspace Write", ui.modeText)
        assertEquals("Ask when approval is needed", ui.approvalText)
        assertEquals("Workspace Write", ui.presetText)
        assertEquals("/home/me", ui.workspaceRoot)
        assertEquals(listOf("read-only", "workspace-write", "custom"), ui.presets.map { it.id })
        assertEquals(listOf("Read Only", "Workspace Write", "Custom"), ui.presets.map { it.label })
        assertFalse(ui.hostReportsEditable)
        assertEquals("Host default for new chats.", ui.message)
    }

    @Test
    fun missingLabelsFallBackToTheHostIds() {
        val policy = dshPolicy.copy(
            modeLabel = null,
            approvalLabel = " ",
            presetLabel = null,
        )
        val ui = SandboxPolicyUi.from("Desk DSH", online(dshHello(sandbox = policy)))
        assertEquals(SandboxUiStatus.SUPPORTED, ui.status)
        assertEquals("workspace-write", ui.modeText)
        assertEquals("ask", ui.approvalText)
        assertEquals("workspace-write", ui.presetText)
    }

    @Test
    fun optionalFieldsAreHiddenWhenTheHostOmitsThem() {
        val policy = SandboxPolicy(mode = "read-only", modeLabel = "Read Only", editable = false)
        val ui = SandboxPolicyUi.from("Desk DSH", online(dshHello(sandbox = policy)))
        assertEquals(SandboxUiStatus.SUPPORTED, ui.status)
        assertEquals("Read Only", ui.modeText)
        assertNull(ui.approvalText)
        assertNull(ui.presetText)
        assertNull(ui.workspaceRoot)
        assertTrue(ui.presets.isEmpty())
    }

    @Test
    fun piLikeHostWithoutTheCapabilityIsClearlyUnsupported() {
        val piHello = HelloMessage(
            protocol = 1,
            harness = "pi",
            name = "Desk Pi",
            capabilities = Capabilities(sandboxPolicy = false, deliveryTicks = true),
            sandbox = null,
        )
        val ui = SandboxPolicyUi.from("Desk Pi", online(piHello))
        assertEquals(SandboxUiStatus.UNSUPPORTED, ui.status)
        assertFalse(ui.isSupported)
        assertNull(ui.policy)
        assertEquals("Desk Pi", ui.connectionName)
        assertEquals("This host does not report sandbox permissions.", ui.message)
    }

    @Test
    fun capabilityFalseIgnoresAStrayPolicyObject() {
        val ui = SandboxPolicyUi.from("Desk Pi", online(dshHello(sandbox = dshPolicy, enabled = false)))
        assertEquals(SandboxUiStatus.UNSUPPORTED, ui.status)
        assertFalse(ui.isSupported)
        assertNull(ui.policy)
    }

    @Test
    fun capabilityTrueWithoutAPolicyIsUnavailable() {
        val ui = SandboxPolicyUi.from("Desk DSH", online(dshHello(sandbox = null)))
        assertEquals(SandboxUiStatus.UNAVAILABLE, ui.status)
        assertFalse(ui.isSupported)
        assertNull(ui.policy)
        assertEquals("The host reports sandbox support but did not send its current policy.", ui.message)
    }

    @Test
    fun capabilityTrueWithABlankModeIsUnavailable() {
        val ui = SandboxPolicyUi.from(
            "Desk DSH",
            online(dshHello(sandbox = SandboxPolicy(mode = "", modeLabel = "Should not be trusted"))),
        )
        assertEquals(SandboxUiStatus.UNAVAILABLE, ui.status)
        assertFalse(ui.isSupported)
        assertNull(ui.policy)
    }

    @Test
    fun aHostReportingEditableStillGetsAReadOnlyDisplay() {
        val ui = SandboxPolicyUi.from(
            "Desk DSH",
            online(dshHello(sandbox = dshPolicy.copy(editable = true))),
        )
        assertEquals(SandboxUiStatus.SUPPORTED, ui.status)
        assertTrue(ui.hostReportsEditable)
        // There is no setter in the v1.3 contract; the UI state never exposes an edit target.
        assertEquals("workspace-write", ui.policy?.mode)
    }

    @Test
    fun offlineConnectingAndAuthStatesAreExplicit() {
        assertEquals(SandboxUiStatus.OFFLINE, SandboxPolicyUi.from("Desk DSH", ConnectionPhase.Offline("No route")).status)
        assertEquals(SandboxUiStatus.CONNECTING, SandboxPolicyUi.from("Desk DSH", ConnectionPhase.Connecting).status)
        assertEquals(SandboxUiStatus.CONNECTING, SandboxPolicyUi.from("Desk DSH", ConnectionPhase.Authenticating).status)
        assertEquals(SandboxUiStatus.CONNECTING, SandboxPolicyUi.from("Desk DSH", ConnectionPhase.Idle).status)
        assertEquals(SandboxUiStatus.UNAVAILABLE, SandboxPolicyUi.from("Desk DSH", ConnectionPhase.AuthProblem("PIN needed")).status)
        assertEquals(
            SandboxUiStatus.UNAVAILABLE,
            SandboxPolicyUi.from("Desk DSH", ConnectionPhase.Incompatible("Protocol 2")).status,
        )
        assertEquals(
            SandboxUiStatus.UNSUPPORTED,
            SandboxPolicyUi.from("Lab Host", ConnectionPhase.Unsupported("future", "Lab Host")).status,
        )
    }

    @Test
    fun noActiveConnectionIsItsOwnState() {
        val ui = SandboxPolicyUi.from(null, null)
        assertEquals(SandboxUiStatus.NO_CONNECTION, ui.status)
        assertFalse(ui.isSupported)
        assertEquals("Connect to a host to see its sandbox permissions.", ui.message)
    }

    @Test
    fun offlineStateNamesTheConnectionAndExplainsHowToSeeIt() {
        val ui = SandboxPolicyUi.from("Desk DSH", ConnectionPhase.Offline("The host went offline."))
        assertEquals(SandboxUiStatus.OFFLINE, ui.status)
        assertEquals("Desk DSH", ui.connectionName)
        assertEquals("Reconnect to the host to see its sandbox permissions.", ui.message)
    }
}
