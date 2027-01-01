@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.tools.PermissionDecision
import com.shounak.localmeshai.ai.tools.ToolPermissionRequest
import com.shounak.localmeshai.utils.GlassDispersionCard
import com.shounak.localmeshai.utils.LiquidGlassButton
import dev.chrisbanes.haze.HazeState

/**
 * Approval card shown above the composer while a tool call waits for the user.
 * Buttons report the choice through [onDecision]; the caller forwards it to the broker.
 */
@Composable
fun ToolPermissionCard(
    request: ToolPermissionRequest,
    hazeState: HazeState,
    onDecision: (PermissionDecision) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember(request.id) { mutableStateOf(false) }
    GlassDispersionCard(
        hazeState = hazeState,
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        blurRadius = 26.dp,
        tintColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        borderAlpha = 0.45f,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Allow ${request.title}?",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (request.detail.isNotBlank()) {
                Text(
                    text = request.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (request.argumentsPreview.isNotBlank()) {
                Text(
                    text = if (expanded) "Hide details" else "Show details",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { expanded = !expanded }
                )
                if (expanded) {
                    Text(
                        text = request.argumentsPreview,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiquidGlassButton(
                    onClick = { onDecision(PermissionDecision.DENY) },
                    hazeState = hazeState,
                    shape = RoundedCornerShape(16.dp),
                    tintColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("Deny", style = MaterialTheme.typography.labelLarge)
                }
                LiquidGlassButton(
                    onClick = { onDecision(PermissionDecision.ALLOW_ALWAYS_THIS_CHAT) },
                    hazeState = hazeState,
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("Always in this chat", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
                LiquidGlassButton(
                    onClick = { onDecision(PermissionDecision.ALLOW_ONCE) },
                    hazeState = hazeState,
                    shape = RoundedCornerShape(16.dp),
                    tintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("Allow once", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
        }
    }
}
