package com.shounak.localmeshai.features

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.hardware.BlePermissions
import com.shounak.localmeshai.ai.hardware.StorageGrant
import com.shounak.localmeshai.ui.screens.SettingsCategory
import com.shounak.localmeshai.ui.screens.SettingsSwitchRow
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.LiquidGlassButton
import dev.chrisbanes.haze.HazeState

/** Settings for the USB / Bluetooth / USB-drive tools. The tools themselves are only offered in chats that show permission cards. */
@Composable
fun WorkspaceHardwareSection(hazeState: HazeState) {
    val context = LocalContext.current
    val appSettings = remember { AppSettings.getInstance(context) }
    val settingsData by appSettings.settings.collectAsState()
    val colors = MaterialTheme.colorScheme
    val grant = remember { StorageGrant(context) }
    var grantedName by remember { mutableStateOf(grant.displayName()) }
    var bluetoothGranted by remember { mutableStateOf(BlePermissions.allGranted(context)) }

    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { grant.grant(uri) }
            .onSuccess { grantedName = grant.displayName() }
            .onFailure { Toast.makeText(context, "Could not keep access to that folder", Toast.LENGTH_SHORT).show() }
    }
    val requestBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        bluetoothGranted = BlePermissions.allGranted(context)
    }

    SettingsCategory(title = "Connected hardware", hazeState = hazeState) {
        SettingsSwitchRow(
            title = "Connected hardware",
            subtitle = "Let the model list USB and Bluetooth devices, talk to USB serial boards and Bluetooth LE gadgets, and read a USB drive you grant. Every action asks first, so \"Ask before sensitive tools\" must stay on. GGUF models only.",
            checked = settingsData.enableHardwareTools,
            onCheckedChange = { enabled -> appSettings.updateSettings { it.copy(enableHardwareTools = enabled) } }
        )
        if (settingsData.enableHardwareTools && !settingsData.askBeforeSensitiveTools) {
            Text(
                "Turn on \"Ask before sensitive tools\" or the hardware tools stay hidden.",
                style = MaterialTheme.typography.bodySmall, color = colors.error
            )
        }

        Text(
            text = grantedName?.let { "USB drive / folder: $it" } ?: "No USB drive or folder granted (read-only access once granted)",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LiquidGlassButton(
                onClick = { pickTree.launch(null) },
                hazeState = hazeState,
                modifier = Modifier.weight(1f).height(44.dp)
            ) {
                Text("Grant access to USB drive / folder", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (grantedName != null) {
                LiquidGlassButton(
                    onClick = { grant.revoke(); grantedName = null },
                    hazeState = hazeState,
                    modifier = Modifier.height(44.dp)
                ) {
                    Text("Revoke", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.error)
                }
            }
        }

        Text(
            text = if (bluetoothGranted) "Bluetooth permissions granted" else "Bluetooth permissions needed for scanning and connecting",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
        )
        LiquidGlassButton(
            onClick = { requestBluetooth.launch(BlePermissions.toRequest()) },
            hazeState = hazeState,
            enabled = !bluetoothGranted,
            modifier = Modifier.fillMaxWidth().height(44.dp)
        ) {
            Text("Bluetooth permissions", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = colors.primary)
        }
    }
}
