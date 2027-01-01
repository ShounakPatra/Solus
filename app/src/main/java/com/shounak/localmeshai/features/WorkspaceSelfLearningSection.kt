package com.shounak.localmeshai.features

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.shounak.localmeshai.ui.screens.SettingsCategory
import com.shounak.localmeshai.ui.screens.SettingsSwitchRow
import com.shounak.localmeshai.utils.AppSettings
import dev.chrisbanes.haze.HazeState

/** Switch for "propose and I approve" learning: the model may offer to save a skill or a memory, never saves on its own. */
@Composable
fun WorkspaceSelfLearningSection(hazeState: HazeState) {
    val context = LocalContext.current
    val appSettings = AppSettings.getInstance(context)
    val settingsData by appSettings.settings.collectAsState()
    SettingsCategory(title = "Learning", hazeState = hazeState) {
        SettingsSwitchRow(
            title = "Let Solus propose skills and memories",
            subtitle = "After a task the model may offer to save a reusable skill or a fact about you. Each offer shows a card with what would be saved; nothing is stored unless you tap Allow. Saved skills can be reviewed or deleted in Manage skills. Needs \"Ask before sensitive tools\". GGUF models only.",
            checked = settingsData.enableSelfLearning,
            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(enableSelfLearning = enabled) } }
        )
        if (settingsData.enableSelfLearning && !settingsData.askBeforeSensitiveTools) {
            Text(
                "Turn on \"Ask before sensitive tools\" or Solus cannot make proposals.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
            )
        }
    }
}
