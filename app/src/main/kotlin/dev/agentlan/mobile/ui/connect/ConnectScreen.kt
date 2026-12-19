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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.data.ConnectionsFile
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.discovery.DiscoveredHost
import dev.agentlan.mobile.discovery.MdnsDiscovery
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Connect screen: the first screen when no connections are saved, and the
 * add/manage surface afterwards. Shows saved connections (select, edit,
 * remove), Wi-Fi discovery results, manual entry and QR pairing. Every added
 * host is verified through `/info` before it is saved.
 */
@Composable
fun ConnectScreen(
    connections: ConnectionsFile,
    discovery: MdnsDiscovery,
    busy: Boolean,
    message: String?,
    onDismissMessage: () -> Unit,
    onOpenManual: (host: String, port: String) -> Unit,
    onScan: () -> Unit,
    onSelect: (SavedConnection) -> Unit,
    onEdit: (SavedConnection) -> Unit,
    onRemove: (SavedConnection) -> Unit,
    onOpenSettings: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val extra = LocalAgentLanExtraColors.current
    var discovering by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<List<DiscoveredHost>>(emptyList()) }
    var discoveryError by remember { mutableStateOf<String?>(null) }
    var discoveryJob by remember { mutableStateOf<Job?>(null) }
    var removeTarget by remember { mutableStateOf<SavedConnection?>(null) }

    DisposableEffect(Unit) {
        onDispose { discoveryJob?.cancel() }
    }

    fun startDiscovery() {
        if (discovering || busy) return
        discovering = true
        discoveryError = null
        discovered = emptyList()
        discoveryJob = scope.launch {
            var received = false
            try {
                discovery.discover(timeoutMs = 6_000).collect { hosts ->
                    received = received || hosts.isNotEmpty()
                    discovered = hosts
                }
                if (!received) {
                    discoveryError = "No AgentLAN host answered on this Wi-Fi. Check that the host is running and the phone is on the same network."
                }
            } catch (error: Exception) {
                discoveryError = error.message?.takeIf { it.isNotBlank() }
                    ?: "Wi-Fi discovery failed. Check that Wi-Fi is on and try again."
            } finally {
                discovering = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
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
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings")
            }
        }

        if (message != null) {
            Spacer(Modifier.height(16.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismissMessage) {
                            Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }
        }

        if (connections.connections.isNotEmpty()) {
            Spacer(Modifier.height(26.dp))
            Text(
                "Saved connections",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            val activeId = connections.resolvedActiveId()
            connections.connections.sortedByDescending { it.lastUsedAt }.forEach { connection ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clickable(enabled = !busy) { onSelect(connection) },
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
                                onClick = { onEdit(connection) },
                                enabled = !busy,
                                colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                            ) { Text("Edit") }
                            TextButton(
                                onClick = { removeTarget = connection },
                                enabled = !busy,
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            onClick = onScan,
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(
                disabledContainerColor = extra.disabledContainer,
                disabledContentColor = extra.disabledText,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text("Scan pairing code")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { onOpenManual("", "3083") },
            enabled = !busy,
            colors = ButtonDefaults.outlinedButtonColors(disabledContentColor = extra.disabledText),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text("Enter address and PIN")
        }
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = { startDiscovery() },
            enabled = !busy,
            colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (discovering) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Searching this Wi-Fi…")
            } else {
                Text("Find hosts on Wi-Fi")
            }
        }

        if (discovered.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("Found on this network", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            discovered.forEach { host ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .clickable(enabled = !busy) { onOpenManual(host.host, host.port.toString()) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(host.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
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

        discoveryError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(28.dp))
        Text(
            "Local network only. Public, cloud and overlay addresses are rejected before any request.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                    onRemove(target)
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) { Text("Cancel") }
            },
        )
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
