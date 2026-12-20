package dev.agentlan.mobile.ui.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.LocalNetworkPolicy
import dev.agentlan.mobile.net.PinRules
import dev.agentlan.mobile.ui.KeepKeyboardClosedOnResume
import dev.agentlan.mobile.ui.theme.LocalAgentLanExtraColors

/**
 * Colours for the connection form fields. Busy fields are disabled, so the
 * label, placeholder, supporting text and border use the explicit disabled
 * tokens instead of Material's 38% alpha blend.
 */
@Composable
private fun connectFieldColors(): TextFieldColors {
    val extra = LocalAgentLanExtraColors.current
    return OutlinedTextFieldDefaults.colors(
        disabledTextColor = extra.disabledText,
        disabledContainerColor = Color.Transparent,
        disabledBorderColor = extra.disabledOutline,
        disabledLabelColor = extra.disabledText,
        disabledPlaceholderColor = extra.disabledText,
        disabledLeadingIconColor = extra.disabledText,
        disabledTrailingIconColor = extra.disabledText,
        disabledSupportingTextColor = extra.disabledText,
    )
}

/**
 * Manual "address + port + PIN" entry. The address is validated against the
 * private-LAN policy before anything is sent; the PIN is six digits. Busy and
 * external errors keep the sheet open so the user can correct the input.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualConnectSheet(
    initialHost: String,
    initialPort: String,
    busy: Boolean,
    error: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (host: String, port: Int, pin: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val extra = LocalAgentLanExtraColors.current
    var address by remember(initialHost, initialPort) { mutableStateOf(initialHost) }
    var port by remember(initialHost, initialPort) { mutableStateOf(initialPort.ifBlank { "3083" }) }
    var pin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy) return
        localError = null
        val entry = LocalNetworkPolicy.parseEntry(address, port)
        val endpoint = entry.endpoint
        if (endpoint == null) {
            localError = entry.error ?: "Enter the host address."
            return
        }
        val pinError = PinRules.validate(pin)
        if (pinError != null) {
            localError = pinError
            return
        }
        val digits = PinRules.normalize(pin) ?: return
        onSubmit(endpoint.host, endpoint.port, digits)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // The sheet is its own window; returning from another app must not
            // reopen the keyboard on a half-typed address or PIN.
            KeepKeyboardClosedOnResume()
            Text("Connect to a host", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "Enter the computer's private LAN address and the 6-digit PIN the AgentLAN host printed.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { value ->
                    address = value
                    localError = null
                    onClearError()
                    LocalNetworkPolicy.embeddedPort(value)?.let { port = it }
                },
                label = { Text("Address") },
                placeholder = { Text("192.168.1.20") },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = port,
                onValueChange = { value ->
                    port = value.filter { it.isDigit() }.take(5)
                    localError = null
                    onClearError()
                },
                label = { Text("Port") },
                supportingText = { Text("DSH hosts use 3083; Pi hosts use 7691.") },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = pin,
                onValueChange = { value ->
                    pin = value.filter { it.isDigit() || it == ' ' }.take(7)
                    localError = null
                    onClearError()
                },
                label = { Text("PIN") },
                supportingText = { Text("Six digits, printed by the host.") },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            val shownError = localError ?: error
            if (shownError != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    shownError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                ) { Text("Cancel") }
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = { submit() },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = extra.disabledContainer,
                        disabledContentColor = extra.disabledText,
                    ),
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Checking")
                    } else {
                        Text("Connect")
                    }
                }
            }
        }
    }
}

/**
 * Edits a saved connection: name, address, port and an optional new PIN.
 * Leaving the PIN blank keeps the sealed PIN that is already stored.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionEditSheet(
    connection: SavedConnection,
    busy: Boolean,
    error: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (name: String, host: String, port: Int, pin: String?, alertsEnabled: Boolean) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val extra = LocalAgentLanExtraColors.current
    var name by remember(connection.id) { mutableStateOf(connection.name) }
    var address by remember(connection.id) { mutableStateOf(connection.host) }
    var port by remember(connection.id) { mutableStateOf(connection.port.toString()) }
    var pin by remember(connection.id) { mutableStateOf("") }
    var alertsEnabled by remember(connection.id) { mutableStateOf(connection.alertsEnabled) }
    var localError by remember(connection.id) { mutableStateOf<String?>(null) }

    fun submit() {
        if (busy) return
        localError = null
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            localError = "Enter a name for this connection."
            return
        }
        if (trimmed.length > 128) {
            localError = "Use at most 128 characters for the name."
            return
        }
        val entry = LocalNetworkPolicy.parseEntry(address, port)
        val endpoint = entry.endpoint
        if (endpoint == null) {
            localError = entry.error ?: "Enter the host address."
            return
        }
        val pinText = pin.trim()
        if (pinText.isNotEmpty()) {
            val pinError = PinRules.validate(pinText)
            if (pinError != null) {
                localError = pinError
                return
            }
        }
        onSave(trimmed, endpoint.host, endpoint.port, pinText.takeIf { it.isNotEmpty() }, alertsEnabled)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // The sheet is its own window; returning from another app must not
            // reopen the keyboard on a half-edited connection.
            KeepKeyboardClosedOnResume()
            Text("Edit connection", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    localError = null
                    onClearError()
                },
                label = { Text("Name") },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { value ->
                    address = value
                    localError = null
                    onClearError()
                    LocalNetworkPolicy.embeddedPort(value)?.let { port = it }
                },
                label = { Text("Address") },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = port,
                onValueChange = { value ->
                    port = value.filter { it.isDigit() }.take(5)
                    localError = null
                    onClearError()
                },
                label = { Text("Port") },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = pin,
                onValueChange = { value ->
                    pin = value.filter { it.isDigit() || it == ' ' }.take(7)
                    localError = null
                    onClearError()
                },
                label = { Text("PIN") },
                supportingText = {
                    Text(
                        if (connection.pinSaved) {
                            "Leave blank to keep the saved PIN. Enter a new 6-digit PIN to replace it."
                        } else {
                            "This connection has no saved PIN. Enter the 6-digit PIN."
                        },
                    )
                },
                singleLine = true,
                enabled = !busy,
                colors = connectFieldColors(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Alerts for this connection", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Show approvals, questions, finished runs and errors in notifications.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!connection.pinSaved && pin.isBlank()) {
                        Text(
                            "Alerts need a saved PIN for this host.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Switch(
                    checked = alertsEnabled,
                    onCheckedChange = {
                        alertsEnabled = it
                        onClearError()
                    },
                    enabled = !busy,
                    colors = SwitchDefaults.colors(
                        disabledCheckedThumbColor = extra.disabledOutline,
                        disabledCheckedTrackColor = extra.disabledContainer,
                        disabledCheckedBorderColor = extra.disabledOutline,
                        disabledCheckedIconColor = extra.disabledText,
                        disabledUncheckedThumbColor = extra.disabledText,
                        disabledUncheckedTrackColor = extra.disabledContainer,
                        disabledUncheckedBorderColor = extra.disabledOutline,
                        disabledUncheckedIconColor = extra.disabledText,
                    ),
                    modifier = Modifier.testTag("edit-alerts-switch"),
                )
            }
            val shownError = localError ?: error
            if (shownError != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    shownError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColors(disabledContentColor = extra.disabledText),
                ) { Text("Cancel") }
                Spacer(Modifier.width(6.dp))
                Button(
                    onClick = { submit() },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = extra.disabledContainer,
                        disabledContentColor = extra.disabledText,
                    ),
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Saving")
                    } else {
                        Text("Save")
                    }
                }
            }
        }
    }
}
