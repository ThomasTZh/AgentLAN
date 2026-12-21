package dev.agentlan.mobile.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.data.ConnectionsFile
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.discovery.DiscoveredHost
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/** Everything the Connect screen renders; produced by [ConnectScreen]. */
data class ConnectUiState(
    val connections: ConnectionsFile = ConnectionsFile(),
    val busy: Boolean = false,
    val message: String? = null,
    val discovering: Boolean = false,
    val discovered: List<DiscoveredHost> = emptyList(),
    /** Empty-result or NsdManager failure text shown below the discovery button. */
    val discoveryNotice: String? = null,
    /** True after any completed scan; the discovery button then reads "Search again". */
    val searchCompleted: Boolean = false,
    val nearby: NearbyPermissionView = NearbyPermissionView(),
    val rationaleVisible: Boolean = false,
    val requestInFlight: Boolean = false,
    val localNetwork: LocalNetworkPermissionView = LocalNetworkPermissionView(),
    val localRationaleVisible: Boolean = false,
    val localRequestInFlight: Boolean = false,
)

/** Callbacks for the Connect screen. */
data class ConnectActions(
    val onDismissMessage: () -> Unit = {},
    val onOpenManual: (host: String, port: String) -> Unit = { _, _ -> },
    val onScan: () -> Unit = {},
    val onSelect: (SavedConnection) -> Unit = {},
    val onEdit: (SavedConnection) -> Unit = {},
    val onRemove: (SavedConnection) -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    /** Discovery button: starts a scan, shows the rationale, requests the permission or opens settings. */
    val onSearch: () -> Unit = {},
    /** Filled Allow of the rationale dialog. */
    val onRationaleAllow: () -> Unit = {},
    /** Not now, Back or outside dismissal of the rationale dialog. */
    val onRationaleDismiss: () -> Unit = {},
    /** "Allow nearby devices" of the denied (can ask again) inline banner. */
    val onDeniedAllow: () -> Unit = {},
    /** "Open settings" of the permanently-denied banner. */
    val onOpenNearbySettings: () -> Unit = {},
    /** Filled Allow of the Android 17+ local-network rationale. */
    val onLocalRationaleAllow: () -> Unit = {},
    /** Not now, Back or outside dismissal of the local-network rationale. */
    val onLocalRationaleDismiss: () -> Unit = {},
    /** "Allow local network" of the denied/dismissed inline banner. */
    val onLocalDeniedAllow: () -> Unit = {},
    /** "Open settings" of the permanently-denied local-network banner. */
    val onOpenLocalNetworkSettings: () -> Unit = {},
)

/**
 * Pure Connect screen: saved connections, Wi-Fi discovery, Android 17+
 * local-network permission and nearby-devices permission rationales/inline
 * banners, manual entry and QR pairing. All state is passed in and every
 * interaction is a callback, so the first-run, denied, permanently-denied and
 * discovery states are covered by Compose UI tests without Android permission
 * APIs.
 */
@Composable
fun ConnectContent(
    state: ConnectUiState,
    actions: ConnectActions,
    modifier: Modifier = Modifier,
) {
    val extra = LocalAgentLanExtraColors.current
    var removeTarget by remember { mutableStateOf<SavedConnection?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "A",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("AgentLAN", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "Chat with hosts on your local network",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = actions.onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings")
            }
        }

        if (state.message != null) {
            Spacer(Modifier.height(16.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        state.message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = actions.onDismissMessage) {
                            Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
        }

        // Android 17+ local-network access applies to every connection path
        // (saved hosts, manual entry, QR pairing and discovery). Keep the inline
        // guidance visible whenever it is off, unless its rationale dialog is open.
        val showLocalDeniedBanner = !state.localRationaleVisible &&
            (state.localNetwork.showDeniedBanner || state.localNetwork.showPermanentlyDeniedBanner)
        if (showLocalDeniedBanner) {
            Spacer(Modifier.height(16.dp))
            LocalNetworkDeniedBanner(
                permanentlyDenied = state.localNetwork.showPermanentlyDeniedBanner,
                enabled = !state.busy && !state.localRequestInFlight,
                onAllow = actions.onLocalDeniedAllow,
                onOpenSettings = actions.onOpenLocalNetworkSettings,
            )
        }

        if (state.connections.connections.isNotEmpty()) {
            Spacer(Modifier.height(26.dp))
            Text(
                "Saved connections",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            val activeId = state.connections.resolvedActiveId()
            state.connections.connections.sortedByDescending { it.lastUsedAt }.forEach { connection ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clickable(enabled = !state.busy) { actions.onSelect(connection) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .background(
                                        if (connection.id == activeId) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                        RoundedCornerShape(5.dp),
                                    ),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    connection.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    connectionSummary(connection),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = { actions.onEdit(connection) },
                                enabled = !state.busy,
                                colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                            ) { Text("Edit") }
                            TextButton(
                                onClick = { removeTarget = connection },
                                enabled = !state.busy,
                                colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                            ) { Text("Remove") }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(26.dp))
        Text(
            "Add a host",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Start the AgentLAN host on your computer and keep the phone on the same Wi-Fi. " +
                "The host prints a 6-digit PIN and may show a pairing QR code.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = actions.onScan,
            enabled = !state.busy,
            colors = ButtonDefaults.buttonColors(
                disabledContainerColor = extra.disabledContainer,
                disabledContentColor = extra.disabledText,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp),
        ) {
            Text("Scan pairing code")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { actions.onOpenManual("", "3083") },
            enabled = !state.busy,
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = extra.disabledText),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp),
        ) {
            Text("Enter address and PIN")
        }
        Spacer(Modifier.height(4.dp))
        val discoveryEnabled = !state.busy && !state.discovering && !state.requestInFlight &&
            !state.rationaleVisible && !state.localRequestInFlight && !state.localRationaleVisible
        TextButton(
            onClick = actions.onSearch,
            enabled = discoveryEnabled,
            colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("find-hosts"),
        ) {
            if (state.discovering) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(NearbyPermissionRules.DISCOVERY_SEARCHING)
            } else {
                Text(
                    if (state.searchCompleted) NearbyPermissionRules.DISCOVERY_SEARCH_AGAIN
                    else NearbyPermissionRules.DISCOVERY_IDLE,
                )
            }
        }

        val showDeniedBanner = !state.rationaleVisible &&
            (state.nearby.showDeniedBanner || state.nearby.showPermanentlyDeniedBanner)
        if (showDeniedBanner) {
            Spacer(Modifier.height(8.dp))
            NearbyDeniedBanner(
                permanentlyDenied = state.nearby.showPermanentlyDeniedBanner,
                enabled = !state.busy && !state.requestInFlight,
                onAllow = actions.onDeniedAllow,
                onOpenSettings = actions.onOpenNearbySettings,
            )
        }

        if (state.discovered.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Found on this network",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            state.discovered.forEach { host ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .testTag("discovery-result-${host.endpointKey}")
                        .clickable(enabled = !state.busy) { actions.onOpenManual(host.host, host.port.toString()) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                host.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val hint = host.harnessHint?.let { " · ${Protocol.harnessLabel(it)}" }.orEmpty()
                            Text(
                                "${displayEndpoint(host.host, host.port)}$hint",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            "Use",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                "Tap a host, then enter the 6-digit PIN the host shows.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        state.discoveryNotice?.let {
            Spacer(Modifier.height(8.dp))
            // The empty-scan message is supporting text, not an error; real
            // discovery failures keep the Error role.
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it == NearbyPermissionRules.EMPTY_RESULT) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.testTag("discovery-error"),
            )
        }

        Spacer(Modifier.height(28.dp))
        Text(
            "Local network only. Public, cloud and overlay addresses are rejected before any request.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (state.localRationaleVisible) {
        LocalNetworkRationaleDialog(
            enabled = !state.localRequestInFlight && !state.busy,
            onAllow = actions.onLocalRationaleAllow,
            onDismiss = actions.onLocalRationaleDismiss,
        )
    }

    if (state.rationaleVisible) {
        NearbyRationaleDialog(
            enabled = !state.requestInFlight && !state.busy,
            onAllow = actions.onRationaleAllow,
            onDismiss = actions.onRationaleDismiss,
        )
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove ${target.name}?") },
            text = {
                Text("The saved PIN and any offline chats for this connection are removed from this phone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    actions.onRemove(target)
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("Cancel") }
            },
        )
    }
}

/**
 * First-run / re-shown nearby-devices rationale. Allow is a filled button, Not
 * now is a text button; Back and outside dismissal count as Not now.
 */
@Composable
fun NearbyRationaleDialog(
    enabled: Boolean = true,
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("nearby-rationale"),
        title = { Text(NearbyPermissionRules.RATIONALE_TITLE) },
        text = { Text(NearbyPermissionRules.RATIONALE_BODY) },
        confirmButton = {
            Button(
                onClick = onAllow,
                enabled = enabled,
                modifier = Modifier.testTag("nearby-allow"),
            ) { Text(NearbyPermissionRules.RATIONALE_ALLOW) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("nearby-not-now"),
            ) { Text(NearbyPermissionRules.RATIONALE_NOT_NOW) }
        },
    )
}

/**
 * Inline nearby-devices banner below the discovery button: surfaceVariant with
 * Subtle text and an Accent text action (not an error card).
 */
@Composable
fun NearbyDeniedBanner(
    permanentlyDenied: Boolean,
    enabled: Boolean = true,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("nearby-denied-banner"),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                if (permanentlyDenied) NearbyPermissionRules.PERMANENTLY_DENIED_BANNER
                else NearbyPermissionRules.DENIED_BANNER,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = if (permanentlyDenied) onOpenSettings else onAllow,
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    modifier = Modifier.testTag(
                        if (permanentlyDenied) "nearby-open-settings" else "nearby-allow",
                    ),
                ) {
                    Text(
                        if (permanentlyDenied) NearbyPermissionRules.PERMANENTLY_DENIED_ACTION
                        else NearbyPermissionRules.DENIED_ACTION,
                    )
                }
            }
        }
    }
}

/**
 * First-run / re-shown Android 17+ local-network rationale. Allow is a filled
 * button, Not now is a text button; Back and outside dismissal count as Not now.
 */
@Composable
fun LocalNetworkRationaleDialog(
    enabled: Boolean = true,
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("local-network-rationale"),
        title = { Text(LocalNetworkPermissionRules.RATIONALE_TITLE) },
        text = { Text(LocalNetworkPermissionRules.RATIONALE_BODY) },
        confirmButton = {
            Button(
                onClick = onAllow,
                enabled = enabled,
                modifier = Modifier.testTag("local-network-allow"),
            ) { Text(LocalNetworkPermissionRules.RATIONALE_ALLOW) }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("local-network-not-now"),
            ) { Text(LocalNetworkPermissionRules.RATIONALE_NOT_NOW) }
        },
    )
}

/**
 * Inline Android 17+ local-network banner: surfaceVariant with Subtle text and
 * an Accent text action (not an error card), shown whenever the required
 * permission is off so manual, QR, saved-host and discovery paths all carry
 * clear recovery guidance.
 */
@Composable
fun LocalNetworkDeniedBanner(
    permanentlyDenied: Boolean,
    enabled: Boolean = true,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val extra = LocalAgentLanExtraColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("local-network-denied-banner"),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                if (permanentlyDenied) LocalNetworkPermissionRules.PERMANENTLY_DENIED_BANNER
                else LocalNetworkPermissionRules.DENIED_BANNER,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = if (permanentlyDenied) onOpenSettings else onAllow,
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                    modifier = Modifier.testTag(
                        if (permanentlyDenied) "local-network-open-settings" else "local-network-allow",
                    ),
                ) {
                    Text(
                        if (permanentlyDenied) LocalNetworkPermissionRules.PERMANENTLY_DENIED_ACTION
                        else LocalNetworkPermissionRules.DENIED_ACTION,
                    )
                }
            }
        }
    }
}

internal fun displayEndpoint(host: String, port: Int): String {
    val shown = if (host.contains(':')) "[$host]" else host
    return "$shown:$port"
}

internal fun connectionSummary(connection: SavedConnection): String {
    val parts = mutableListOf(displayEndpoint(connection.host, connection.port))
    connection.harness?.let { harness ->
        if (Protocol.isSupportedHarness(harness)) {
            parts.add(Protocol.harnessLabel(harness))
        } else if (harness.isNotBlank()) {
            parts.add("${harness} (not supported yet)")
        }
    }
    if (!connection.pinSaved) parts.add("PIN not saved")
    return parts.joinToString(" · ")
}
