package com.shounak.localmeshai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.tools.JavaScriptRunReport
import com.shounak.localmeshai.ai.tools.ToolUse
import org.json.JSONObject

/**
 * Collapsible card for one run_javascript call. Shows the code, each console line as a step, then the result or
 * error and timing. Collapsed by default. Tool results arrive only after the run ends, so the card is not live.
 */
@Composable
internal fun JavaScriptRunCard(use: ToolUse, cardKey: String) {
    var expanded by rememberSaveable(cardKey) { mutableStateOf(false) }
    val code = remember(use.arguments) { runCatching { JSONObject(use.arguments).optString("code") }.getOrDefault("") }
    val parsed = remember(use.result) { JavaScriptRunReport.parse(use.result) }
    val failed = parsed == null || parsed.error != null
    val status = if (failed) "Error" else "Done in ${parsed?.durationMs ?: 0} ms"
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
    ) {
        Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("JavaScript", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(status, style = MaterialTheme.typography.labelSmall,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (expanded) "▴" else "▾", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (expanded) {
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)) {
                    Text(code, Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()).padding(8.dp),
                        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                if (parsed == null) {
                    Text(use.result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        fontFamily = FontFamily.Monospace)
                } else {
                    parsed.logs.forEachIndexed { index, line ->
                        Text("Step ${index + 1}: $line", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                    parsed.result?.let { Text("Result: $it", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    parsed.error?.let {
                        Text("Error: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                            fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}
