package com.shounak.localmeshai.features

import com.shounak.localmeshai.ui.components.AppIcons

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.tools.McpToolRegistry
import com.shounak.localmeshai.models.state.MAX_LOCAL_API_PORT
import com.shounak.localmeshai.models.state.MIN_LOCAL_API_PORT
import com.shounak.localmeshai.models.state.McpConfigCodec
import com.shounak.localmeshai.models.state.McpEndpointConfig
import com.shounak.localmeshai.models.state.McpServerStatus
import com.shounak.localmeshai.models.state.McpServerStatusKind
import com.shounak.localmeshai.services.LocalApiServerController
import com.shounak.localmeshai.ui.screens.SettingsCategory
import com.shounak.localmeshai.ui.screens.SettingsSwitch
import com.shounak.localmeshai.ui.screens.SettingsSwitchRow
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.LiquidGlassButton
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun WorkspaceLocalApiServerSection(hazeState: HazeState) {
    val context = LocalContext.current
    val appSettings = remember { AppSettings.getInstance(context) }
    val settingsData by appSettings.settings.collectAsState()
    val serverState by LocalApiServerController.state.collectAsState()
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        LocalApiServerController.syncFromSettings(context)
    }

    var portDraft by remember(settingsData.localApiPort) {
        mutableStateOf(settingsData.localApiPort.toString())
    }
    var tokenVisible by remember { mutableStateOf(false) }

    SettingsCategory(title = "Local OpenAI-Compatible API Server", hazeState = hazeState) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (serverState.isRunning) Color(0xFF1B5E20).copy(alpha = 0.16f) else colors.surfaceContainerLow,
            border = BorderStroke(
                0.8.dp,
                if (serverState.isRunning) Color(0xFF66BB6A).copy(alpha = 0.45f)
                else colors.outlineVariant.copy(alpha = 0.40f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (serverState.isRunning) "Server Active" else "Server Stopped",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (serverState.isRunning) Color(0xFF81C784) else colors.onSurface
                    )
                    Text(
                        text = "${serverState.totalRequests} reqs · ${serverState.lastLatencyMs} ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
                Text(
                    text = serverState.baseUrl,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = colors.primary
                )
                Text(
                    text = "Endpoints: GET /v1/models, POST /v1/chat/completions (JSON + SSE), POST /v1/embeddings",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                serverState.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                }
            }
        }

        LiquidGlassButton(
            onClick = {
                if (serverState.isRunning) {
                    LocalApiServerController.stopServer(context)
                } else {
                    LocalApiServerController.startServer(context)
                }
            },
            hazeState = hazeState,
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = RoundedCornerShape(12.dp),
            tintColor = if (serverState.isRunning) colors.error.copy(alpha = 0.24f) else colors.primary.copy(alpha = 0.24f)
        ) {
            Icon(
                imageVector = if (serverState.isRunning) AppIcons.Stop else AppIcons.Play,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (serverState.isRunning) colors.error else colors.primary
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (serverState.isRunning) "Stop Local API Server" else "Start Local API Server",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (serverState.isRunning) colors.error else colors.primary
            )
        }

        SettingsSwitchRow(
            title = "Allow LAN access (0.0.0.0)",
            subtitle = "Off = bind strictly to 127.0.0.1 loopback. Enabling LAN exposes authenticated access on your local network.",
            checked = settingsData.localApiAllowLan,
            onCheckedChange = { allowLan ->
                appSettings.updateSettings { it.copy(localApiAllowLan = allowLan) }
                LocalApiServerController.restartIfRunning(context)
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = portDraft,
                onValueChange = { input ->
                    if (input.length <= 5 && input.all { it.isDigit() }) {
                        portDraft = input
                    }
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Port ($MIN_LOCAL_API_PORT–$MAX_LOCAL_API_PORT)") }
            )
            com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                onClick = {
                    val parsed = portDraft.toIntOrNull()
                    if (parsed == null || parsed !in MIN_LOCAL_API_PORT..MAX_LOCAL_API_PORT) {
                        Toast.makeText(
                            context,
                            "Port must be between $MIN_LOCAL_API_PORT and $MAX_LOCAL_API_PORT",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        appSettings.updateSettings { it.copy(localApiPort = parsed) }
                        LocalApiServerController.restartIfRunning(context)
                        Toast.makeText(context, "Saved API port $parsed", Toast.LENGTH_SHORT).show()
                    }
                },
                enabled = portDraft.toIntOrNull() in MIN_LOCAL_API_PORT..MAX_LOCAL_API_PORT
            ) {
                Text("Apply")
            }
        }

        OutlinedTextField(
            value = settingsData.localApiBearerToken,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Bearer Auth Token") },
            visualTransformation = if (tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { tokenVisible = !tokenVisible }) {
                        Icon(
                            imageVector = if (tokenVisible) AppIcons.VisibilityOff else AppIcons.Visibility,
                            contentDescription = if (tokenVisible) "Hide token" else "Reveal token"
                        )
                    }
                    IconButton(onClick = {
                        copyTextToClipboard(context, "Solus Local API Token", settingsData.localApiBearerToken)
                        Toast.makeText(context, "Bearer token copied", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(AppIcons.Copy, contentDescription = "Copy Bearer token")
                    }
                }
            }
        )

        com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
            onClick = {
                appSettings.regenerateLocalApiBearerToken()
                LocalApiServerController.restartIfRunning(context)
                Toast.makeText(context, "Generated new Bearer token", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Regenerate Bearer Token")
        }
    }
}

@Composable
fun WorkspaceMcpClientSection(hazeState: HazeState) {
    val context = LocalContext.current
    val appSettings = remember { AppSettings.getInstance(context) }
    val settingsData by appSettings.settings.collectAsState()
    val mcpState by McpToolRegistry.state.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(settingsData.mcpEnabled, settingsData.mcpEndpointsJson, settingsData.approvedMcpTools) {
        McpToolRegistry.syncFromSettings(context)
    }

    var nameDraft by remember { mutableStateOf("") }
    var urlDraft by remember { mutableStateOf("") }
    var bearerDraft by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }

    SettingsCategory(title = "MCP Servers & Tool Permissions", hazeState = hazeState) {
        SettingsSwitchRow(
            title = "Enable external MCP tools",
            subtitle = "Connect via JSON-RPC 2.0 over HTTP/SSE to user-approved local or remote MCP tool servers.",
            checked = settingsData.mcpEnabled,
            onCheckedChange = { enabled ->
                appSettings.updateSettings { it.copy(mcpEnabled = enabled) }
            }
        )

        OutlinedTextField(
            value = nameDraft,
            onValueChange = { nameDraft = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Server label (e.g. Local Notes MCP)") }
        )
        OutlinedTextField(
            value = urlDraft,
            onValueChange = {
                urlDraft = it
                addError = null
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Endpoint URL (http:// or https://)") }
        )
        OutlinedTextField(
            value = bearerDraft,
            onValueChange = { bearerDraft = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Optional Bearer token") },
            visualTransformation = PasswordVisualTransformation()
        )
        addError?.let { err ->
            Text(err, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                onClick = {
                    val result = runCatching {
                        val validUrl = McpConfigCodec.validateUrl(urlDraft)
                        val cleanName = nameDraft.trim().ifEmpty { validUrl.substringAfter("://").substringBefore('/') }
                        val next = mcpState.endpoints + McpEndpointConfig(
                            id = "mcp_${UUID.randomUUID().toString().replace("-", "").take(8)}",
                            name = cleanName,
                            url = validUrl,
                            enabled = true,
                            bearerToken = bearerDraft.trim()
                        )
                        val encoded = McpConfigCodec.encode(next)
                        appSettings.updateSettings { it.copy(mcpEndpointsJson = encoded, mcpEnabled = true) }
                        nameDraft = ""
                        urlDraft = ""
                        bearerDraft = ""
                    }
                    result.onFailure { addError = it.message ?: "Invalid MCP endpoint" }
                    result.onSuccess {
                        coroutineScope.launch { McpToolRegistry.refreshTools(context) }
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add Server")
            }

            com.shounak.localmeshai.utils.SolusGlassOutlinedButton(
                onClick = {
                    coroutineScope.launch { McpToolRegistry.refreshTools(context) }
                },
                enabled = !mcpState.isRefreshing && mcpState.endpoints.any { it.enabled },
                modifier = Modifier.weight(1f)
            ) {
                Icon(AppIcons.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (mcpState.isRefreshing) "Scanning..." else "Discover Tools")
            }
        }

        mcpState.lastError?.takeIf { it.isNotBlank() }?.let { err ->
            Text(
                text = "Discovery warning: $err",
                style = MaterialTheme.typography.bodySmall,
                color = colors.error
            )
        }

        if (mcpState.endpoints.isNotEmpty()) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))
            Text(
                text = "Configured Endpoints (${mcpState.endpoints.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onSurfaceVariant
            )
            mcpState.endpoints.forEach { endpoint ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(AppIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(endpoint.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(endpoint.url, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    SettingsSwitch(
                        checked = endpoint.enabled,
                        onCheckedChange = { enabled ->
                            val updated = mcpState.endpoints.map {
                                if (it.id == endpoint.id) it.copy(enabled = enabled) else it
                            }
                            appSettings.updateSettings { it.copy(mcpEndpointsJson = McpConfigCodec.encode(updated)) }
                        }
                    )
                    IconButton(onClick = {
                        val updated = mcpState.endpoints.filterNot { it.id == endpoint.id }
                        val cleanedApprovals = settingsData.approvedMcpTools.filterNot {
                            it.startsWith("${endpoint.id}::")
                        }.toSet()
                        appSettings.updateSettings {
                            it.copy(
                                mcpEndpointsJson = McpConfigCodec.encode(updated),
                                approvedMcpTools = cleanedApprovals
                            )
                        }
                    }) {
                        Icon(AppIcons.Delete, contentDescription = "Remove MCP server", tint = colors.error)
                    }
                }
                val status = mcpState.serverStatus[endpoint.id] ?: McpServerStatus()
                val busy = status.kind == McpServerStatusKind.CHECKING
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = mcpStatusLabel(status),
                        style = MaterialTheme.typography.bodySmall,
                        color = when (status.kind) {
                            McpServerStatusKind.ERROR -> colors.error
                            McpServerStatusKind.CONNECTED -> Color(0xFF81C784)
                            else -> colors.onSurfaceVariant
                        },
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { coroutineScope.launch { McpToolRegistry.checkEndpoint(context, endpoint.id) } },
                            enabled = !busy
                        ) { Text("Check") }
                        OutlinedButton(
                            onClick = { coroutineScope.launch { McpToolRegistry.checkEndpoint(context, endpoint.id, reconnect = true) } },
                            enabled = !busy
                        ) { Text("Reconnect") }
                    }
                }
            }
        }

        if (mcpState.discoveredTools.isNotEmpty()) {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f))
            Text(
                text = "Discovered Tools — on = always allowed, off = asks each time",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onSurfaceVariant
            )
            mcpState.discoveredTools.forEach { tool ->
                val isApproved = tool.approvalKey in settingsData.approvedMcpTools
                SettingsSwitchRow(
                    title = "${tool.toolName} (${tool.endpointName})",
                    subtitle = tool.description,
                    checked = isApproved,
                    onCheckedChange = { approve ->
                        appSettings.updateSettings { current ->
                            val next = if (approve) {
                                current.approvedMcpTools + tool.approvalKey
                            } else {
                                current.approvedMcpTools - tool.approvalKey
                            }
                            current.copy(approvedMcpTools = next)
                        }
                    }
                )
            }
        }
    }
}

private fun mcpStatusLabel(status: McpServerStatus): String = when (status.kind) {
    McpServerStatusKind.NOT_CHECKED -> "Not checked"
    McpServerStatusKind.CHECKING -> "Checking…"
    McpServerStatusKind.CONNECTED -> "Connected · ${status.toolCount} tools / ${status.resourceCount} resources / " +
        "${status.promptCount} prompts" + (status.message?.let { " · $it" } ?: "")
    McpServerStatusKind.ERROR -> "Error: ${status.message ?: "unknown"}"
}

private fun copyTextToClipboard(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
}
