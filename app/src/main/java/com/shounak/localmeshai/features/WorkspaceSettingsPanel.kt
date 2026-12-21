@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shounak.localmeshai.features

import com.shounak.localmeshai.ui.components.AppIcons

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalConfiguration
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.LiquidGlassButton
import com.shounak.localmeshai.ui.screens.SettingsSwitchRow
import com.shounak.localmeshai.ui.screens.SettingsCategory
import dev.chrisbanes.haze.HazeState
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.utils.CacheCleanupCoordinator
import com.shounak.localmeshai.utils.CleanupReason
import com.shounak.localmeshai.utils.ModelRuntimeCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WorkspaceSettingsPanel(models: List<ModelInfo>, hazeState: HazeState) {
    WorkspaceBackupSection(hazeState = hazeState)
    WorkspaceProfilesSection(models = models, hazeState = hazeState)
    WorkspaceStorageSection(hazeState = hazeState)
    WorkspaceAccessibilitySection(hazeState = hazeState)
}

@Composable
fun WorkspaceBackupSection(hazeState: HazeState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtimeBusy by ModelRuntimeCoordinator.isRuntimeBusy.collectAsState()
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var includeAttachments by remember { mutableStateOf(false) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }

    fun runOperation(block: suspend () -> String) {
        if (working) return
        working = true
        status = null
        scope.launch {
            try { status = block() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { status = error.message ?: "Operation failed; existing data was preserved" }
            finally { working = false }
        }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) runOperation { WorkspaceBackup(context).export(uri, includeAttachments) }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreUri = uri }
    val appSettings = com.shounak.localmeshai.utils.AppSettings.getInstance(context)
    val settingsData by appSettings.settings.collectAsState()

    SettingsCategory(title = "🗂 Backup & Import", hazeState = hazeState) {
        Text("Back up chats, memories and settings. Model weights, access tokens and document indexes are excluded.", style = MaterialTheme.typography.bodySmall)
        Text("Backups contain private conversations. Choose a location you trust.", style = MaterialTheme.typography.bodySmall)
        SettingsSwitchRow(
            title = "Automatic Chat Backup",
            subtitle = "Saves chats to Documents/Solus/${com.shounak.localmeshai.data.ChatBackupManager.BACKUP_FILE_NAME} when you leave the app, and restores them if chat history is empty",
            checked = settingsData.enableAutoChatBackup,
            onCheckedChange = { enabled ->
                appSettings.updateSettings { it.copy(enableAutoChatBackup = enabled) }
            },
            enabled = !working
        )
        if (settingsData.enableAutoChatBackup) {
            val autoState by com.shounak.localmeshai.data.ChatBackupManager.backupState.collectAsState()
            val lastMs = remember(autoState) { com.shounak.localmeshai.data.ChatBackupManager.lastBackupMs(context) }
            val autoLine = when (val s = autoState) {
                is com.shounak.localmeshai.models.state.ChatBackupState.BackingUp -> "Backing up chats…"
                is com.shounak.localmeshai.models.state.ChatBackupState.Restoring -> "Restoring chats from automatic backup…"
                is com.shounak.localmeshai.models.state.ChatBackupState.RestoreSuccess -> "Chats restored from automatic backup"
                is com.shounak.localmeshai.models.state.ChatBackupState.Failed -> s.error
                else -> if (lastMs > 0L) "Last automatic backup: " + android.text.format.DateUtils.getRelativeTimeSpanString(lastMs) else "No automatic backup yet. It runs when you leave the app."
            }
            Text(autoLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        SettingsSwitchRow(
            title = "Include available attachments",
            subtitle = "Add available photos, audio and documents to the backup",
            checked = includeAttachments,
            onCheckedChange = { includeAttachments = it },
            enabled = !working
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        SettingsGlassAction(
            "Export backup",
            AppIcons.Upload,
            hazeState,
            enabled = !working && !runtimeBusy,
            onClick = { export.launch("Solus-backup.zip") }
        )
        SettingsGlassAction(
            "Restore backup",
            AppIcons.Download,
            hazeState,
            enabled = !working && !runtimeBusy,
            onClick = { restore.launch(arrayOf("application/zip", "application/octet-stream")) }
        )
        if (runtimeBusy) Text("Finish the active model operation to export or restore.", style = MaterialTheme.typography.bodySmall)
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    restoreUri?.let { uri ->
        GlassActionDialog(
            hazeState = hazeState,
            onDismiss = { restoreUri = null },
            title = "Restore this backup?",
            confirmLabel = "Restore",
            confirmEnabled = !runtimeBusy && !working,
            onConfirm = { restoreUri = null; runOperation { WorkspaceBackup(context).restore(uri) } }
        ) {
            Text("Chats and saved memories will be added. Existing data will be preserved, and duplicate memories will be skipped. Portable app settings will be applied. Restoring the same backup again will skip already imported data.")
        }
    }
}

@Composable
fun WorkspaceProfilesSection(models: List<ModelInfo>, hazeState: HazeState) {
    val runtimeBusy by ModelRuntimeCoordinator.isRuntimeBusy.collectAsState()
    var profileDialog by remember { mutableStateOf(false) }

    SettingsCategory(title = "🧠 Model Profiles", hazeState = hazeState) {
        Text("Save custom instructions, context limits and supported sampling settings for each model.", style = MaterialTheme.typography.bodySmall)
        SettingsGlassAction(
            "Per-model profiles",
            AppIcons.Tune,
            hazeState,
            enabled = !runtimeBusy && models.isNotEmpty(),
            onClick = { profileDialog = true }
        )
        if (runtimeBusy) Text("Finish the active model operation to change profiles.", style = MaterialTheme.typography.bodySmall)
    }

    if (profileDialog) {
        ModelProfilesDialog(models, hazeState, onDismiss = { profileDialog = false })
    }
}

@Composable
fun WorkspaceStorageSection(hazeState: HazeState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtimeBusy by ModelRuntimeCoordinator.isRuntimeBusy.collectAsState()
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var storage by remember { mutableStateOf<StorageSnapshot?>(null) }

    LaunchedEffect(Unit) {
        storage = withContext(Dispatchers.IO) { StorageDashboard.inspect(context) }
    }

    fun runOperation(block: suspend () -> String) {
        if (working) return
        working = true
        status = null
        scope.launch {
            try { status = block() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { status = error.message ?: "Operation failed; existing data was preserved" }
            finally { working = false }
        }
    }

    SettingsCategory(title = "💾 Storage", hazeState = hazeState) {
        storage?.let { values ->
            listOf(
                "Models" to values.models,
                "Chat attachments" to values.attachments,
                "Knowledge base" to values.knowledge,
                "Cache (including temporary attachments)" to values.cache,
                "Available on internal storage" to values.available
            ).forEach { (label, bytes) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Text(StorageDashboard.format(bytes), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        SettingsGlassAction(
            "Refresh storage",
            AppIcons.Refresh,
            hazeState,
            enabled = !working,
            onClick = {
                runOperation {
                    storage = withContext(Dispatchers.IO) { StorageDashboard.inspect(context) }
                    "Storage usage refreshed"
                }
            }
        )
        SettingsGlassAction(
            "Clear unused cache",
            AppIcons.ClearAll,
            hazeState,
            enabled = !working && !runtimeBusy,
            onClick = {
                runOperation {
                    val result = withContext(Dispatchers.IO) { CacheCleanupCoordinator.getInstance(context).executeCleanupNow(CleanupReason.Explicit) }
                    storage = withContext(Dispatchers.IO) { StorageDashboard.inspect(context) }
                    "Removed ${result.deletedFilesCount} unused cache items. Active resources were preserved; ${result.failuresCount} cleanup failures."
                }
            }
        )
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
fun WorkspaceAccessibilitySection(hazeState: HazeState) {
    val context = LocalContext.current
    val preferences = remember(context) { WorkspacePreferences.get(context) }
    val revision by preferences.revision.collectAsState()

    SettingsCategory(title = "♿ Accessibility", hazeState = hazeState) {
        SettingsSwitchRow(
            title = "Reduce decorative motion",
            subtitle = "Limit decorative movement and animated transitions",
            checked = remember(revision) { preferences.reduceMotion },
            onCheckedChange = preferences::setReduceMotion
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        SettingsSwitchRow(
            title = "Larger touch targets",
            subtitle = "Make supported buttons easier to tap",
            checked = remember(revision) { preferences.largeControls },
            onCheckedChange = preferences::setLargeControls
        )
    }
}

@Composable
private fun ModelProfilesDialog(models: List<ModelInfo>, hazeState: HazeState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val preferences = WorkspacePreferences.get(ctx)
    var selectedId by remember { mutableStateOf(models.first().id) }
    val selected = models.firstOrNull { it.id == selectedId } ?: models.first()
    var menu by remember { mutableStateOf(false) }
    var system by remember(selectedId) { mutableStateOf(preferences.profile(selectedId).systemPrompt) }
    var context by remember(selectedId) { mutableStateOf(preferences.profile(selectedId).contextTokens?.toString().orEmpty()) }
    var temperature by remember(selectedId) { mutableStateOf(preferences.profile(selectedId).temperature?.toString().orEmpty()) }
    var topP by remember(selectedId) { mutableStateOf(preferences.profile(selectedId).topP?.toString().orEmpty()) }
    var topK by remember(selectedId) { mutableStateOf(preferences.profile(selectedId).topK?.toString().orEmpty()) }
    var backendPreference by remember(selectedId) { mutableStateOf(preferences.profile(selectedId).backendPreference) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy by ModelRuntimeCoordinator.isRuntimeBusy.collectAsState()
    val gguf = selected.bundle?.isGguf ?: selected.fileName.endsWith(".gguf", true)
    val npuSnapshot by produceState<com.shounak.localmeshai.ai.NpuCapabilitySnapshot?>(initialValue = null, key1 = selectedId) {
        value = withContext(Dispatchers.IO) {
            com.shounak.localmeshai.ai.NpuCapabilityDetector.detect(ctx, selectedId)
        }
    }
    val colors = MaterialTheme.colorScheme
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassDispersionCard(
            hazeState = hazeState,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.92f),
            cornerRadius = 24.dp,
            blurRadius = 30.dp,
            tintColor = colors.surfaceContainerHigh.copy(alpha = 0.55f),
            borderAlpha = 0.45f,
            contentPadding = PaddingValues(20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Model profile",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface
                    )
                    LiquidGlassButton(
                        onClick = onDismiss,
                        hazeState = hazeState,
                        modifier = Modifier.size(34.dp),
                        shape = RoundedCornerShape(17.dp),
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "Close",
                            modifier = Modifier.size(16.dp),
                            tint = colors.onSurfaceVariant
                        )
                    }
                }

                // Model Selector Button with Dropdown
                Box {
                    SettingsGlassAction(
                        label = selected.name,
                        icon = AppIcons.ExpandMore,
                        hazeState = hazeState,
                        onClick = { menu = true }
                    )
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .glassEffect(
                                hazeState = hazeState,
                                shape = RoundedCornerShape(16.dp),
                                blurRadius = 24.dp,
                                tintColor = colors.surfaceContainerHigh.copy(alpha = 0.85f),
                                borderAlpha = 0.40f
                            )
                    ) {
                        models.sortedBy { it.name }.forEach { model ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        model.name,
                                        fontWeight = if (model.id == selectedId) FontWeight.Bold else FontWeight.Normal,
                                        color = if (model.id == selectedId) colors.primary else colors.onSurface
                                    )
                                },
                                onClick = {
                                    selectedId = model.id
                                    menu = false
                                    error = null
                                }
                            )
                        }
                    }
                }

                Text(
                    text = "Blank fields use model defaults. Saving reloads this model if it is currently selected. Runtime context limits and RAM/device safety checks still apply.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.85f)
                )

                // Input fields styled with glass container colors and smooth rounded corners
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = colors.surfaceContainerHighest.copy(alpha = 0.28f),
                    focusedContainerColor = colors.surfaceContainerHighest.copy(alpha = 0.45f),
                    unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.35f),
                    focusedBorderColor = colors.primary.copy(alpha = 0.70f),
                    unfocusedLabelColor = colors.onSurfaceVariant,
                    focusedLabelColor = colors.primary
                )
                val fieldShape = RoundedCornerShape(14.dp)

                OutlinedTextField(
                    value = system,
                    onValueChange = { system = it },
                    label = { Text("Custom system instructions") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    shape = fieldShape,
                    colors = fieldColors
                )

                OutlinedTextField(
                    value = context,
                    onValueChange = { context = it },
                    label = { Text("Context limit (tokens)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = fieldShape,
                    colors = fieldColors
                )

                Text(
                    text = "Backend override",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface
                )
                val demotedBackend = remember(selectedId, backendPreference) {
                    com.shounak.localmeshai.utils.InitCrashGuard.getDemotedBackend(ctx, selectedId)
                }
                if (demotedBackend != null && backendPreference == null) {
                    Text(
                        text = "Auto-demoted to $demotedBackend after a previous native initialization crash. Select a backend below to override manually.",
                        style = MaterialTheme.typography.bodySmall,
                        color = androidx.compose.ui.graphics.Color(0xFFF59E0B)
                    )
                }
                val npuLabel = npuSnapshot?.primaryBadgeLabel ?: "NPU"
                val npuAvailable = npuSnapshot?.anyNpuSupported == true
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        null to "Global default",
                        "AUTO" to "Auto",
                        "NPU" to npuLabel,
                        "VULKAN" to "GPU",
                        "CPU" to "CPU (4 threads)"
                    ).forEach { (prefValue, label) ->
                        val chipEnabled = if (prefValue == "NPU") npuAvailable else true
                        val isSelected = backendPreference == prefValue
                        FilterChip(
                            selected = isSelected,
                            enabled = chipEnabled,
                            onClick = { if (chipEnabled) backendPreference = prefValue },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }

                if (gguf) {
                    OutlinedTextField(
                        value = temperature,
                        onValueChange = { temperature = it },
                        label = { Text("Temperature (0–2)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = fieldShape,
                        colors = fieldColors
                    )
                    OutlinedTextField(
                        value = topP,
                        onValueChange = { topP = it },
                        label = { Text("Top P (0.01–1)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = fieldShape,
                        colors = fieldColors
                    )
                    OutlinedTextField(
                        value = topK,
                        onValueChange = { topK = it },
                        label = { Text("Top K (1–200)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = fieldShape,
                        colors = fieldColors
                    )
                } else {
                    Text(
                        text = "Sampling overrides are available for GGUF models. This runtime uses its own sampling defaults.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.75f)
                    )
                }

                error?.let {
                    Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
                }

                // Buttons
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiquidGlassButton(
                        onClick = onDismiss,
                        hazeState = hazeState,
                        modifier = Modifier.height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f)
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    }

                    LiquidGlassButton(
                        onClick = {
                            try {
                                fun integer(value: String) = if (value.isBlank()) null else value.toIntOrNull() ?: error("Enter a whole number")
                                fun decimal(value: String) = if (value.isBlank()) null else value.toFloatOrNull() ?: error("Enter a valid number")
                                if (backendPreference in setOf("NPU", "VULKAN", "GPU", "AUTO")) {
                                    com.shounak.localmeshai.utils.InitCrashGuard.clearBackendFallback(
                                        ctx,
                                        selectedId,
                                        if (backendPreference == "VULKAN" || backendPreference == "GPU") {
                                            com.shounak.localmeshai.utils.InitCrashGuard.BACKEND_GPU
                                        } else if (backendPreference == "NPU") {
                                            com.shounak.localmeshai.utils.InitCrashGuard.BACKEND_NPU
                                        } else {
                                            null
                                        }
                                    )
                                }
                                preferences.setProfile(
                                    selectedId,
                                    ModelProfile(
                                        system.trim(),
                                        integer(context),
                                        if (gguf) decimal(temperature) else null,
                                        if (gguf) decimal(topP) else null,
                                        if (gguf) integer(topK) else null,
                                        backendPreference
                                    )
                                )
                                onDismiss()
                            } catch (problem: Exception) {
                                error = problem.message
                            }
                        },
                        enabled = !busy,
                        hazeState = hazeState,
                        modifier = Modifier
                            .height(44.dp)
                            .border(0.9.dp, colors.primary.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        tintColor = colors.primary.copy(alpha = 0.25f)
                    ) {
                        Text("Save profile", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGlassAction(label: String, icon: ImageVector, hazeState: HazeState, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    LiquidGlassButton(onClick = onClick, hazeState = hazeState, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .border(0.9.dp, colors.primary.copy(alpha = 0.50f), shape),
        shape = shape, tintColor = colors.primary.copy(alpha = 0.20f),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = colors.primary)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
