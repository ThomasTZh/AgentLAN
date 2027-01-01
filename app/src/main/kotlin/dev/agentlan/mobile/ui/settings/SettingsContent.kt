package dev.agentlan.mobile.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.data.CollapseTiming
import dev.agentlan.mobile.data.FoldedReplies
import dev.agentlan.mobile.data.FollowUpMode
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.data.TextSizePreset
import dev.agentlan.mobile.data.ThemeMode
import dev.agentlan.mobile.data.WorkDetailsMode
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.ui.chat.SelectionPickerContent
import dev.agentlan.mobile.ui.connect.LocalNetworkPermissionRules
import dev.agentlan.mobile.ui.connect.LocalNetworkSettingsAction
import dev.agentlan.mobile.ui.connect.NearbyPermissionRules
import dev.agentlan.mobile.ui.connect.NearbySettingsAction
import dev.agentlan.mobile.ui.connect.displayEndpoint
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

private enum class SettingsPicker {
    WORK_DETAILS,
    COLLAPSE_TIMING,
    FOLDED_REPLIES,
    SEND_WHILE_WORKING,
}

/**
 * Pure settings screen: theme override, whole-app text size (Small, Normal,
 * Large radio rows with a live preview card), Chat display (Work details and
 * When to Collapse Work Details rows with DSH option pickers), notification
 * permission state with a clear explanation path, Nearby devices permission
 * status/actions, per-connection alert toggles, the read-only sandbox policy
 * of the active host, the Background section (alert status and Stop AgentLAN),
 * battery-optimization shortcut when needed and a neutral privacy footer. No
 * Android APIs are used here so states and callbacks are covered by Compose UI
 * tests.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
) {
    val extra = LocalAgentLanExtraColors.current
    var openPicker by remember { mutableStateOf<SettingsPicker?>(null) }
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
                        colors = RadioButtonDefaults.colors(
                            unselectedColor = MaterialTheme.colorScheme.outline,
                        ),
                    )
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Text size",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("text-size-heading"),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "Choose how large text appears across AgentLAN. Small is the current default.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            TextSizePreset.entries.forEach { preset ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onTextSizeChange(preset) }
                        .testTag("text-size-${preset.wire}")
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.textSize == preset,
                        onClick = { actions.onTextSizeChange(preset) },
                        colors = RadioButtonDefaults.colors(
                            unselectedColor = MaterialTheme.colorScheme.outline,
                        ),
                    )
                    Text(preset.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Spacer(Modifier.height(4.dp))
            TextSizePreview(state.textSize)

            SectionHeader("Chat display")
            SettingsPickerRow(
                title = "Work details",
                description = "Choose how much detail to show for tool calls",
                value = state.workDetailsMode.label,
                rowTag = "work-details-row",
                valueTag = "work-details-value",
                onClick = { openPicker = SettingsPicker.WORK_DETAILS },
            )
            Spacer(Modifier.height(6.dp))
            SettingsPickerRow(
                title = "When to Collapse Work Details",
                description = "Choose when to automatically collapse work details",
                value = state.collapseTiming.label,
                rowTag = "collapse-timing-row",
                valueTag = "collapse-timing-value",
                onClick = { openPicker = SettingsPicker.COLLAPSE_TIMING },
            )
            if (state.workDetailsMode != WorkDetailsMode.VERBOSE) {
                Spacer(Modifier.height(6.dp))
                SettingsPickerRow(
                    title = "Replies After Collapse",
                    description = "Choose which assistant replies stay visible when work details collapse",
                    value = state.foldedReplies.label,
                    rowTag = "folded-replies-row",
                    valueTag = "folded-replies-value",
                    onClick = { openPicker = SettingsPicker.FOLDED_REPLIES },
                )
            }

            SectionHeader("Composer")
            SettingsPickerRow(
                title = "Send while working",
                description = "Queue sends after the current reply; Steer redirects the running reply now. Long-press Send to choose for one message.",
                value = state.sendWhileWorking.label,
                rowTag = "send-while-working-row",
                valueTag = "send-while-working-value",
                onClick = { openPicker = SettingsPicker.SEND_WHILE_WORKING },
            )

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

            SectionHeader("Local network")
            Text(
                LocalNetworkPermissionRules.statusText(state.localNetworkPermissionStatus),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("local-network-status"),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                LocalNetworkPermissionRules.SETTINGS_DESCRIPTION,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (LocalNetworkPermissionRules.settingsAction(state.localNetworkPermissionStatus)) {
                LocalNetworkSettingsAction.ALLOW -> {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { actions.onAllowLocalNetwork() },
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = extra.disabledContainer,
                            disabledContentColor = extra.disabledText,
                        ),
                        modifier = Modifier.testTag("local-network-allow"),
                    ) { Text(LocalNetworkPermissionRules.DENIED_ACTION) }
                }

                LocalNetworkSettingsAction.OPEN_SETTINGS -> {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { actions.onOpenLocalNetworkSettings() },
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = extra.disabledContainer,
                            disabledContentColor = extra.disabledText,
                        ),
                        modifier = Modifier.testTag("local-network-open-settings"),
                    ) { Text(LocalNetworkPermissionRules.PERMANENTLY_DENIED_ACTION) }
                }

                LocalNetworkSettingsAction.NONE -> Unit
            }

            SectionHeader("Nearby devices")
            Text(
                NearbyPermissionRules.statusText(state.nearbyPermissionStatus),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("nearby-status"),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                NearbyPermissionRules.SETTINGS_DESCRIPTION,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (NearbyPermissionRules.settingsAction(state.nearbyPermissionStatus)) {
                NearbySettingsAction.ALLOW -> {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { actions.onAllowNearby() },
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = extra.disabledContainer,
                            disabledContentColor = extra.disabledText,
                        ),
                        modifier = Modifier.testTag("nearby-allow"),
                    ) { Text(NearbyPermissionRules.DENIED_ACTION) }
                }

                NearbySettingsAction.OPEN_SETTINGS -> {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { actions.onOpenNearbySettings() },
                        colors = ButtonDefaults.buttonColors(
                            disabledContainerColor = extra.disabledContainer,
                            disabledContentColor = extra.disabledText,
                        ),
                        modifier = Modifier.testTag("nearby-open-settings"),
                    ) { Text(NearbyPermissionRules.PERMANENTLY_DENIED_ACTION) }
                }

                NearbySettingsAction.NONE -> Unit
            }

            SectionHeader("Alerts")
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

            SectionHeader("Sandbox permissions")
            SandboxPolicyContent(ui = state.sandboxPolicy)

            SectionHeader("Background")
            Text(
                state.alertsSummary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("background-status"),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Going back or pressing Home keeps alerts running. " +
                    "Swiping AgentLAN away from Recents stops it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Stopping turns off background alerts and closes all connections. " +
                    "AgentLAN stays stopped until you open it again.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.backgroundAlertsRunning) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { actions.onStopAgentLan() },
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = extra.disabledContainer,
                        disabledContentColor = extra.disabledText,
                    ),
                    modifier = Modifier.testTag("stop-agentlan"),
                ) { Text("Stop AgentLAN") }
            }

            SectionHeader("Battery")
            when {
                state.showBatteryShortcut -> Card(
                    colors = CardDefaults.cardColors(containerColor = extra.warningContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            "Android may pause background alerts to save battery. Allow AgentLAN to run without battery optimization if alerts stop while the screen is off.",
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.onWarningContainer,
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
                    color = extra.success,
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

    openPicker?.let { picker ->
        val title = when (picker) {
            SettingsPicker.WORK_DETAILS -> "Work details"
            SettingsPicker.COLLAPSE_TIMING -> "When to Collapse Work Details"
            SettingsPicker.FOLDED_REPLIES -> "Replies After Collapse"
            SettingsPicker.SEND_WHILE_WORKING -> "Send while working"
        }
        val options = when (picker) {
            SettingsPicker.WORK_DETAILS -> WorkDetailsMode.entries.map { it.wire to it.label }
            SettingsPicker.COLLAPSE_TIMING -> CollapseTiming.entries.map { it.wire to it.label }
            SettingsPicker.FOLDED_REPLIES -> FoldedReplies.entries.map { it.wire to it.label }
            SettingsPicker.SEND_WHILE_WORKING -> FollowUpMode.entries.map { it.wire to it.label }
        }
        val selectedId = when (picker) {
            SettingsPicker.WORK_DETAILS -> state.workDetailsMode.wire
            SettingsPicker.COLLAPSE_TIMING -> state.collapseTiming.wire
            SettingsPicker.FOLDED_REPLIES -> state.foldedReplies.wire
            SettingsPicker.SEND_WHILE_WORKING -> state.sendWhileWorking.wire
        }
        val optionTagPrefix = when (picker) {
            SettingsPicker.WORK_DETAILS -> "work-details-option"
            SettingsPicker.COLLAPSE_TIMING -> "collapse-timing-option"
            SettingsPicker.FOLDED_REPLIES -> "folded-replies-option"
            SettingsPicker.SEND_WHILE_WORKING -> "send-while-working-option"
        }
        ModalBottomSheet(
            onDismissRequest = { openPicker = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            SelectionPickerContent(
                title = title,
                options = options,
                selectedId = selectedId,
                enabled = true,
                onSelect = { id ->
                    when (picker) {
                        SettingsPicker.WORK_DETAILS -> actions.onWorkDetailsChange(WorkDetailsMode.fromWire(id))
                        SettingsPicker.COLLAPSE_TIMING -> actions.onCollapseTimingChange(CollapseTiming.fromWire(id))
                        SettingsPicker.FOLDED_REPLIES -> actions.onFoldedRepliesChange(FoldedReplies.fromWire(id))
                        SettingsPicker.SEND_WHILE_WORKING -> actions.onSendWhileWorkingChange(FollowUpMode.fromWire(id))
                    }
                    openPicker = null
                },
                optionTagPrefix = optionTagPrefix,
            )
        }
    }
}

@Composable
private fun SettingsPickerRow(
    title: String,
    description: String,
    value: String,
    rowTag: String,
    valueTag: String,
    onClick: () -> Unit,
) {
    val subtle = MaterialTheme.colorScheme.onSurfaceVariant
    val currentOnClick by rememberUpdatedState(onClick)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(rowTag)
            .pointerInput(rowTag) { detectTapGestures { currentOnClick() } }
            .semantics {
                role = Role.Button
                contentDescription = "$title, $value"
                onClick(label = "Change $title") {
                    currentOnClick()
                    true
                }
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = subtle,
            )
        }
        Spacer(Modifier.width(12.dp))
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.heightIn(min = 36.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelMedium,
                    color = subtle,
                    maxLines = 1,
                    modifier = Modifier.testTag(valueTag),
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = subtle,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Live preview of the selected whole-app text size. It is composed inside the
 * same AgentLanTheme as the rest of Settings, so selecting a preset re-sizes
 * this card together with the app: a chat-style body line, a code sample and
 * a caption covering lists, labels, dialogs and controls.
 */
@Composable
private fun TextSizePreview(selected: TextSizePreset) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("text-size-preview"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "Preview · ${selected.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("text-size-preview-label"),
            )
            Text(
                "Chat text sample",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("text-size-preview-body"),
            )
            Text(
                "val textSize = \"${selected.label}\"",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("text-size-preview-code"),
            )
            Text(
                "Messages, lists, settings labels, dialogs and controls scale together.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("text-size-preview-caption"),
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
