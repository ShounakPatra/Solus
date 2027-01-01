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
import com.shounak.localmeshai.ai.tools.SkillPackageException
import com.shounak.localmeshai.ai.tools.SkillPackageFormat
import com.shounak.localmeshai.ai.tools.SkillPackageInfo
import com.shounak.localmeshai.ai.tools.SkillPackageStore
import com.shounak.localmeshai.ai.tools.SkillPackageTools
import com.shounak.localmeshai.ui.components.GlassActionButton
import com.shounak.localmeshai.ui.components.GlassContentDialog
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.glassEffect
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Skill packages" block of the Manage skills dialog: install, enable and delete SKILL.md packages. */
@Composable
internal fun SkillPackagesSection(hazeState: HazeState) {
    val context = LocalContext.current
    val app = remember(context) { AppSettings.getInstance(context) }
    val store = remember(context) { SkillPackageStore.get(context) }
    val settings by app.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<SkillPackageInfo?>(null) }
    val packages by produceState(emptyList<SkillPackageInfo>(), revision) {
        value = withContext(Dispatchers.IO) { runCatching { store.list() }.getOrDefault(emptyList()) }
    }
    val enabled = remember(settings.enabledSkillPackages) { SkillPackageFormat.parseEnabled(settings.enabledSkillPackages) }

    fun setEnabled(name: String, on: Boolean) {
        val names = if (on) enabled + name else enabled - name
        app.updateSettings {
            it.copy(
                enabledSkillPackages = SkillPackageFormat.encodeEnabled(names),
                enabledToolSkills = if (on) it.enabledToolSkills + SkillPackageTools.USE_SKILL else it.enabledToolSkills,
                enableToolCalling = it.enableToolCalling || on
            )
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val input = context.contentResolver.openInputStream(uri) ?: throw SkillPackageException("The file could not be opened")
                    Result.success(input.use { store.install(it) })
                } catch (failure: SkillPackageException) { Result.failure<SkillPackageInfo>(failure)
                } catch (failure: Exception) { Result.failure<SkillPackageInfo>(SkillPackageException("The file could not be read")) }
            }
            result.onSuccess { info -> error = null; setEnabled(info.name, true) }
                .onFailure { error = it.message ?: "Could not install this skill" }
            revision++
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Skill packages", fontWeight = FontWeight.Bold)
        Text("Install SKILL.md packages (.zip, or a single SKILL.md). Enabled packages are listed to the model, which loads the full instructions only when a request matches. Scripts run in the offline JavaScript sandbox and ask first.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        GlassActionButton(hazeState = hazeState, onClick = {
            picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "text/markdown", "text/plain", "application/octet-stream"))
        }) { Text("Install skill (.zip)") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (packages.isEmpty()) Text("No skill packages installed.", style = MaterialTheme.typography.labelSmall)
        packages.forEach { pkg ->
            Box(Modifier.fillMaxWidth().glassEffect(hazeState, RoundedCornerShape(20.dp),
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh, borderAlpha = 0.25f)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pkg.name + if (pkg.version.isNotEmpty()) "  v${pkg.version}" else "", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        SettingsSwitch(pkg.name in enabled, onCheckedChange = { setEnabled(pkg.name, it) })
                    }
                    Text(pkg.description.take(300), style = MaterialTheme.typography.bodySmall)
                    GlassActionButton(hazeState = hazeState, onClick = { pendingDelete = pkg }) { Text("Delete") }
                }
            }
        }
    }

    pendingDelete?.let { pkg ->
        GlassContentDialog(hazeState = hazeState, onDismissRequest = { pendingDelete = null }, title = { Text("Delete ${pkg.name}?") },
            text = { Text("This removes the package and its files from this device.") },
            confirmButton = { GlassActionButton(hazeState = hazeState, onClick = {
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) { store.delete(pkg.name) }
                    if (deleted) setEnabled(pkg.name, false) else error = "Could not delete ${pkg.name}"
                    revision++; pendingDelete = null
                }
            }) { Text("Delete") } },
            dismissButton = { GlassActionButton(hazeState = hazeState, onClick = { pendingDelete = null }) { Text("Cancel") } })
    }
}
