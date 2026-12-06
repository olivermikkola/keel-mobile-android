package com.keelmobile.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.keelmobile.harness.McpServerConfig

@Composable
internal fun AddConnectorForm(onAdd: (String, String) -> String?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var endpoint by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("MCP Connectors", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Choose tools for chat. Keel asks before sending the details of each call.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (expanded) {
            OutlinedTextField(name, { name = it.take(60) }, label = { Text("Connector name") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(endpoint, { endpoint = it.take(2048) }, label = { Text("HTTPS endpoint") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = name.isNotBlank() && endpoint.isNotBlank(), onClick = {
                    error = onAdd(name, endpoint)
                    if (error == null) {
                        expanded = false
                        name = ""
                        endpoint = ""
                    }
                }) { Text("Add connector") }
                TextButton(onClick = { expanded = false; error = null }) { Text("Cancel") }
            }
        } else {
            TextButton(onClick = { expanded = true }) { Text("Add custom connector") }
        }
    }
}

@Composable
internal fun ConnectorSettings(server: McpServerConfig, state: KeelUiState, controller: KeelController) {
    var expanded by rememberSaveable(server.id) { mutableStateOf(false) }
    var token by remember(server.id) { mutableStateOf("") }
    var confirmRemove by rememberSaveable(server.id) { mutableStateOf(false) }
    val loading = server.id in state.mcpLoading
    val hasToken = server.id in state.mcpAuthenticated
    Surface(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            loading -> "Finding tools…"
                            server.enabled -> "${server.tools.size} tools available"
                            server.requiresAuth && !hasToken -> "Token required"
                            else -> "Off"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = server.enabled,
                    enabled = !loading,
                    onCheckedChange = { controller.toggleConnector(server.id) },
                    modifier = Modifier.semantics { contentDescription = "Enable ${server.name}" }
                )
            }
            state.mcpStatus[server.id]?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            TextButton(onClick = { expanded = !expanded; token = "" }) {
                Text(if (expanded) "Hide details" else "Connector details")
            }
            if (expanded) {
                Text(server.endpointUrl, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.take(4096) },
                    label = { Text(if (hasToken) "Replace bearer token" else "Bearer token") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = token.isNotBlank() && !loading, onClick = {
                        controller.saveConnectorToken(server.id, token)
                        token = ""
                    }) { Text("Save token") }
                    if (hasToken) {
                        TextButton(enabled = !loading, onClick = { controller.saveConnectorToken(server.id, "") }) {
                            Text("Remove token")
                        }
                    }
                }
                if (server.enabled) {
                    TextButton(enabled = !loading, onClick = { controller.refreshConnector(server.id) }) {
                        Text("Refresh tools")
                    }
                    server.tools.forEach { tool ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(tool.remoteName, style = MaterialTheme.typography.titleSmall)
                                if (tool.description.isNotBlank()) Text(tool.description, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(
                                checked = tool.toolName !in state.preferences.disabledMcpTools,
                                enabled = !loading,
                                onCheckedChange = { controller.toggleConnectorTool(tool.toolName) },
                                modifier = Modifier.semantics { contentDescription = "Enable ${tool.remoteName}" }
                            )
                        }
                    }
                }
                if (state.preferences.customConnectors.any { it.id == server.id }) {
                    TextButton(enabled = !loading, onClick = { confirmRemove = true }) { Text("Remove connector") }
                }
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove ${server.name}?") },
            text = { Text("Keel will remove this endpoint and its saved token.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    controller.removeConnector(server.id)
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } }
        )
    }
}
