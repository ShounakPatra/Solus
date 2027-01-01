@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shounak.localmeshai.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.tools.StarterApplyResult
import com.shounak.localmeshai.ai.tools.StarterCategories
import com.shounak.localmeshai.ai.tools.StarterCategory
import com.shounak.localmeshai.ai.tools.StarterPack
import com.shounak.localmeshai.ai.tools.KnowledgeResult
import com.shounak.localmeshai.ai.tools.StarterPackApplier
import com.shounak.localmeshai.ai.tools.StarterPackException
import com.shounak.localmeshai.ui.components.GlassActionButton
import com.shounak.localmeshai.ui.components.AdvisorDropdown
import com.shounak.localmeshai.ui.components.GlassContentDialog
import com.shounak.localmeshai.ui.components.defaultPersonas
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Profile" block of the Agent and tools settings: change or re-apply a starter profile, import a profile .json
 * and export the current setup. Applying only adds tools, skills and MCP servers; nothing the user has is removed.
 */
@Composable
internal fun StarterProfileSection(hazeState: HazeState) {
    val context = LocalContext.current
    val app = remember(context) { AppSettings.getInstance(context) }
    val applier = remember(context) { StarterPackApplier(context) }
    val settings by app.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val packs by produceState(emptyList<StarterPack>()) {
        value = withContext(Dispatchers.IO) { runCatching { applier.bundledPacks() }.getOrDefault(emptyList()) }
    }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<StarterPack?>(null) }

    fun describe(pack: StarterPack, result: StarterApplyResult, knowledge: KnowledgeResult? = null): String = buildString {
        append("Applied ${pack.label}.")
        if (result.addedMcpServers.isNotEmpty()) append(" Added MCP servers: ${result.addedMcpServers.joinToString()}.")
        if (result.skippedMcpServers.isNotEmpty()) append(" No room for: ${result.skippedMcpServers.joinToString()}.")
        if (result.missingSkillPackages.isNotEmpty()) append(" Skills not available: ${result.missingSkillPackages.joinToString()}.")
        result.selectedPersona?.let { id ->
            append(" Persona: ${defaultPersonas.firstOrNull { it.id == id }?.title ?: id}.")
        }
        if (knowledge != null && knowledge.total > 0) append(" Reference docs in the knowledge base: ${knowledge.indexed} of ${knowledge.total}.")
        if (pack.ignoredKnowledge > 0) append(" Reference docs in imported files are ignored.")
        if (pack.unknownTools.isNotEmpty()) append(" Ignored unknown tools: ${pack.unknownTools.joinToString()}.")
        if (pack.mcpServers.any { it.needsToken }) append(" Servers that need a token stay off until you add one.")
    }

    fun applyPack(pack: StarterPack) {
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { applier.apply(pack) } }
            // Indexing is slow and optional: a failure here never undoes the profile.
            val knowledge = if (outcome.isSuccess) runCatching { applier.ingestKnowledge(pack) }.getOrNull() else null
            outcome.onSuccess { failed = false; message = describe(pack, it, knowledge) }
                .onFailure { failed = true; message = "Could not apply this profile: ${it.message?.take(120) ?: "unknown error"}" }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val input = context.contentResolver.openInputStream(uri) ?: throw StarterPackException("The file could not be opened")
                    Result.success(input.use { applier.parseImported(it) })
                } catch (failure: com.shounak.localmeshai.ai.tools.SkillPackageException) { Result.failure<StarterPack>(StarterPackException(failure.message.orEmpty()))
                } catch (failure: StarterPackException) { Result.failure<StarterPack>(failure)
                } catch (failure: Exception) { Result.failure<StarterPack>(StarterPackException("The file could not be read")) }
            }
            outcome.onSuccess { failed = false; message = null; pendingImport = it }
                .onFailure { failed = true; message = it.message ?: "Could not read this profile" }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val json = applier.exportCurrent()
                    val output = context.contentResolver.openOutputStream(uri) ?: error("The file could not be opened")
                    output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }
            failed = outcome.isFailure
            message = if (outcome.isSuccess) "Profile exported. It contains no tokens or API keys." else "Could not export the profile"
        }
    }

    val currentId = com.shounak.localmeshai.ai.tools.StarterPackFormat.resolveLegacyId(settings.starterProfileId)
    val currentLabel = when (settings.starterProfileId) {
        "" -> "Not chosen yet"
        StarterPackApplier.SKIPPED -> "None (skipped)"
        else -> packs.firstOrNull { it.id == currentId }?.label ?: settings.starterProfileId
    }
    // Two dropdowns like the model advisor: pick a category, then a profile inside it.
    var pickedCategoryId by remember { mutableStateOf<String?>(null) }
    var pickedPackId by remember { mutableStateOf<String?>(null) }
    val categories = StarterCategories.ALL.filter { category -> packs.any { it.category == category.id } }
    val activeCategory: StarterCategory? = categories.firstOrNull { it.id == pickedCategoryId }
        ?: categories.firstOrNull { it.id == packs.firstOrNull { pack -> pack.id == currentId }?.category }
        ?: categories.firstOrNull()
    val packsInCategory = packs.filter { it.category == activeCategory?.id }
    val activePack: StarterPack? = packsInCategory.firstOrNull { it.id == pickedPackId }
        ?: packsInCategory.firstOrNull { it.id == currentId }
        ?: packsInCategory.firstOrNull()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Profile", fontWeight = FontWeight.Bold)
        Text("A profile switches on a set of tools, skill packages and MCP servers and selects a matching chat persona. Applying one only adds to what you already have. Current: $currentLabel",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (activeCategory != null && activePack != null) {
            AdvisorDropdown(
                label = "Category", options = categories, selected = activeCategory, optionLabel = { it.label },
                onSelect = { pickedCategoryId = it.id; pickedPackId = null }, hazeState = hazeState
            )
            AdvisorDropdown(
                label = "Profile", options = packsInCategory, selected = activePack, optionLabel = { it.label },
                onSelect = { pickedPackId = it.id }, hazeState = hazeState
            )
            Box(Modifier.fillMaxWidth().glassEffect(hazeState, RoundedCornerShape(20.dp),
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh, borderAlpha = 0.25f)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(activePack.label, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        Text(activePack.summary, style = MaterialTheme.typography.labelSmall)
                    }
                    Text(listOf(activePack.description, activePack.knowledgeNote).filter { it.isNotEmpty() }.joinToString(". "),
                        style = MaterialTheme.typography.bodySmall)
                    GlassActionButton(hazeState = hazeState, onClick = { applyPack(activePack) }) {
                        Text(if (activePack.id == currentId) "Re-apply" else "Apply")
                    }
                }
            }
        }
        GlassActionButton(hazeState = hazeState, onClick = {
            importPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }) { Text("Import profile (.json)") }
        GlassActionButton(hazeState = hazeState, onClick = { exportPicker.launch("solus-profile.json") }) { Text("Export current profile") }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    pendingImport?.let { pack ->
        GlassContentDialog(hazeState = hazeState, onDismissRequest = { pendingImport = null }, title = { Text("Apply ${pack.label}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(pack.description.ifEmpty { "Imported profile" })
                    Text("Adds: ${pack.summary}. Skill packages come only from the ones bundled with Solus.", style = MaterialTheme.typography.bodySmall)
                    if (pack.mcpServers.isNotEmpty()) {
                        Text("MCP servers are added switched off. Review each address before you turn one on:", style = MaterialTheme.typography.bodySmall)
                        pack.mcpServers.forEach { Text("${it.name}: ${it.url}", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            },
            confirmButton = { GlassActionButton(hazeState = hazeState, onClick = { applyPack(pack); pendingImport = null }) { Text("Apply") } },
            dismissButton = { GlassActionButton(hazeState = hazeState, onClick = { pendingImport = null }) { Text("Cancel") } })
    }
}
