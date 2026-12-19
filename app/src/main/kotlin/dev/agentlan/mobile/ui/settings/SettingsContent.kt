package dev.agentlan.mobile.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.ui.connect.displayEndpoint
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/**
 * Pure settings screen: theme override, notification permission state with a
 * clear explanation path, per-connection alert toggles, battery-optimization
 * shortcut when needed and a neutral privacy footer. No Android APIs are used
 * here so states and callbacks are covered by Compose UI tests.
 */
@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    val extra = LocalAgentLanExtraColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { actions.onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            SectionHeader("Appearance")
            Text(
                "Follow Android or choose a theme for AgentLAN.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            ThemeMode.entries.forEach { mode ->
                val label = when (mode) {
                    ThemeMode.SYSTEM -> "System"
                    ThemeMode.LIGHT -> "Light"
                    ThemeMode.DARK -> "Dark"
                }
                val wire = when (mode) {
                    ThemeMode.SYSTEM -> "system"
                    ThemeMode.LIGHT -> "light"
                    ThemeMode.DARK -> "dark"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onThemeChange(mode) }
                        .testTag("theme-$wire")
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.themeMode == mode,
                        onClick = { actions.onThemeChange(mode) },
                    )
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }

            SectionHeader("Notifications")
            Text(
                if (state.notificationsAllowed) "Notifications are allowed." else "Notifications are off.",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("notification-status"),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Alerts show the connection name, chat title, event kind and a short preview of the prompt or question. PINs, session cookies and full transcripts are never included.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            if (!state.notificationsAllowed && state.notificationsRequestable) {
                Button(
                    onClick = { actions.onRequestNotifications() },
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = extra.disabledContainer,
                        disabledContentColor = extra.disabledText,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("allow-notifications"),
                ) { Text("Allow notifications") }
                Spacer(Modifier.height(4.dp))
            }
            TextButton(
                onClick = { actions.onOpenNotificationSettings() },
                colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                modifier = Modifier.testTag("open-notification-settings"),
            ) {
                Text(if (state.notificationsAllowed) "Notification settings" else "Open notification settings")
            }

            SectionHeader("Alerts")
            Text(
                state.alertsSummary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("alerts-summary"),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "The alert service stays connected to every host with alerts on, even while AgentLAN is in the background. It never sends chat messages.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (state.connections.isEmpty()) {
                Text(
                    "Add a host connection first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.connections.sortedBy { it.name.lowercase() }.forEach { connection ->
                    ConnectionAlertRow(
                        connection = connection,
                        onToggle = { checked -> actions.onToggleAlerts(connection.id, checked) },
                    )
                }
            }

            SectionHeader("Battery")
            when {
                state.showBatteryShortcut -> Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "Android may pause background alerts to save battery. Allow AgentLAN to run without battery optimization if alerts stop while the screen is off.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { actions.onOpenBatterySettings() },
                            colors = ButtonDefaults.buttonColors(
                                disabledContainerColor = extra.disabledContainer,
                                disabledContentColor = extra.disabledText,
                            ),
                            modifier = Modifier.testTag("battery-settings"),
                        ) { Text("Battery optimization settings") }
                    }
                }

                state.batteryOptimizationIgnored -> Text(
                    "Battery optimization is not restricting alerts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("battery-ok"),
                )

                else -> Text(
                    "Battery optimization only matters while alerts are on.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "AgentLAN is local-network only. No cloud, no accounts, no telemetry.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun ConnectionAlertRow(
    connection: SavedConnection,
    onToggle: (Boolean) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    connection.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${displayEndpoint(connection.host, connection.port)}${
                        connection.harness?.takeIf { it.isNotBlank() }?.let { " · ${Protocol.harnessLabel(it)}" }.orEmpty()
                    }",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!connection.pinSaved) {
                    Text(
                        "Alerts need a saved PIN for this host.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = connection.alertsEnabled,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("alerts-toggle-${connection.id}"),
            )
        }
    }
}
