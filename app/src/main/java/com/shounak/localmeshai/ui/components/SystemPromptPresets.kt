package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.tools.StarterCategories

/**
 * Persona chips grouped by category. The chips of [currentCategoryId] come first, then the other categories in their
 * usual order. When [currentCategoryId] is null, the category of the selected persona is used.
 */
@Composable
fun SystemPromptPresetsBar(
    selectedPersonaId: String,
    hazeState: dev.chrisbanes.haze.HazeState,
    onSelectPersona: (PersonaPreset) -> Unit,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
    currentCategoryId: String? = null
) {
    val firstCategory = currentCategoryId
        ?: defaultPersonas.firstOrNull { it.id == selectedPersonaId }?.category
        ?: StarterCategories.DEFAULT
    val ordered = defaultPersonas.sortedBy { if (it.category == firstCategory) -1 else StarterCategories.indexOf(it.category) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ordered.forEach { persona ->
            val isSelected = persona.id == selectedPersonaId
            val personaAccent = when (persona.id) {
                "default" -> accentColor
                "coder" -> Color(0xFF38BDF8)
                "eli5" -> Color(0xFFA78BFA)
                "proofreader" -> Color(0xFF34D399)
                "translator" -> Color(0xFFF472B6)
                else -> when (persona.category) {
                    "work" -> Color(0xFF34D399)
                    "code" -> Color(0xFF38BDF8)
                    "learn" -> Color(0xFFA78BFA)
                    "maker" -> Color(0xFFFBBF24)
                    "creative" -> Color(0xFFF472B6)
                    "daily" -> Color(0xFFFB923C)
                    else -> accentColor
                }
            }
            FloatingBlurChip(hazeState = hazeState, selected = isSelected,
                onClick = { onSelectPersona(persona) }, accent = personaAccent) {
                Text(persona.title, style = MaterialTheme.typography.labelSmall,
                    color = personaAccent)
            }
        }
    }
}
