package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.ai.hub.HubCompatibleModels
import com.shounak.localmeshai.ai.hub.HubEmbedderCandidate
import com.shounak.localmeshai.ai.hub.HubPiperVoice
import com.shounak.localmeshai.ai.hub.HubSttCandidate
import com.shounak.localmeshai.ai.hub.RamVerdict
import dev.chrisbanes.haze.HazeState
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * One row of the Hugging Face browser. [payload] is the candidate the picker registers when the row is
 * chosen. [heavy] marks a download above a quarter of the phone's RAM (shown in amber).
 */
data class HubBrowseItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val ramNote: String,
    val heavy: Boolean,
    val payload: Any
)

private const val BROWSE_MAX_ROWS = 30
private val WARNING_COLOR = Color(0xFFF59E0B)

private sealed interface HubBrowseState {
    data object Loading : HubBrowseState
    data class Failed(val reason: String) : HubBrowseState
    data class Ready(val items: List<HubBrowseItem>) : HubBrowseState
}

/**
 * "Browse Hugging Face…" dialog shared by the voice, read-aloud, document-search and advisor pickers.
 * [load] runs once when the dialog opens. The list is filtered on the client and capped at 30 rows.
 */
@Composable
internal fun HubBrowseDialog(
    hazeState: HazeState,
    title: String,
    load: suspend () -> List<HubBrowseItem>,
    onPick: (HubBrowseItem) -> Unit,
    onDismiss: () -> Unit
) {
    var state by remember { mutableStateOf<HubBrowseState>(HubBrowseState.Loading) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        state = try {
            HubBrowseState.Ready(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HubBrowseState.Failed(
                com.shounak.localmeshai.utils.NetworkUtils.friendlyErrorMessage(
                    e,
                    target = "Hugging Face",
                    fallback = "Couldn't reach Hugging Face. Please try again."
                )
            )
        }
    }
    val colors = MaterialTheme.colorScheme
    GlassContentDialog(
        onDismissRequest = onDismiss,
        hazeState = hazeState,
        title = {
            Text(title, fontWeight = FontWeight.Bold, color = colors.onSurface)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search models") }
                )
                when (val current = state) {
                    HubBrowseState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Searching Hugging Face…", color = colors.onSurfaceVariant)
                    }
                    is HubBrowseState.Failed -> {
                        val friendly = com.shounak.localmeshai.utils.NetworkUtils.friendlyErrorMessage(
                            current.reason,
                            target = "Hugging Face"
                        )
                        val displayText = if (
                            friendly.contains("Hugging Face", ignoreCase = true) ||
                            friendly.contains("No internet", ignoreCase = true)
                        ) friendly else "Couldn't reach Hugging Face: $friendly"
                        Text(displayText, color = colors.error)
                    }
                    is HubBrowseState.Ready -> {
                        val shown = current.items
                            .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) || it.subtitle.contains(query, ignoreCase = true) }
                            .take(BROWSE_MAX_ROWS)
                        if (shown.isEmpty()) {
                            Text("No compatible models match.", color = colors.onSurfaceVariant)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            shown.forEach { item ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onPick(item) }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Text(item.title, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                                    Text(item.subtitle, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                                    Text(
                                        item.ramNote,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (item.heavy) WARNING_COLOR else colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            GlassActionButton(onClick = onDismiss, hazeState = hazeState) {
                Text("Close")
            }
        }
    )
}

/** Last item of a picker's dropdown. Disabled with a hint when no Hugging Face token is saved. */
@Composable
internal fun HubBrowseMenuItem(hasToken: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    DropdownMenuItem(
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Browse Hugging Face…",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hasToken) colors.primary else colors.onSurfaceVariant
                )
                if (!hasToken) {
                    Text(
                        "Add a Hugging Face token in Settings to browse the Hub.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        },
        onClick = onClick,
        enabled = hasToken
    )
}

internal fun hubMegabytes(bytes: Long): String = String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)

internal fun sttBrowseItems(candidates: List<HubSttCandidate>, totalRamGb: Double): List<HubBrowseItem> =
    candidates.map { candidate ->
        val hint = HubCompatibleModels.ramHint(candidate.totalBytes, totalRamGb)
        HubBrowseItem(
            key = candidate.id,
            title = candidate.repoId,
            subtitle = (if (candidate.englishOnly) "English only" else "Multilingual") +
                " · Whisper ONNX · " + hubMegabytes(candidate.totalBytes),
            ramNote = hint.text,
            heavy = hint.verdict == RamVerdict.Heavy,
            payload = candidate
        )
    }

internal fun piperBrowseItems(voices: List<HubPiperVoice>, totalRamGb: Double): List<HubBrowseItem> =
    voices.map { voice ->
        val hint = HubCompatibleModels.ramHint(voice.totalBytes, totalRamGb)
        HubBrowseItem(
            key = voice.id,
            title = voice.displayName,
            subtitle = "${voice.languageCode} · ${voice.quality} · " + hubMegabytes(voice.totalBytes),
            ramNote = hint.text,
            heavy = hint.verdict == RamVerdict.Heavy,
            payload = voice
        )
    }

internal fun mmsBrowseItems(voices: List<com.shounak.localmeshai.ai.tts.HubMmsVoice>, totalRamGb: Double): List<HubBrowseItem> =
    voices.map { voice ->
        val hint = HubCompatibleModels.ramHint(voice.totalBytes, totalRamGb)
        HubBrowseItem(
            key = voice.id,
            title = voice.repoId,
            subtitle = "MMS (Meta) · " + com.shounak.localmeshai.ai.tts.MmsTtsVoices.languageName(voice.languageCode) +
                " · " + hubMegabytes(voice.totalBytes),
            ramNote = hint.text,
            heavy = hint.verdict == RamVerdict.Heavy,
            payload = voice
        )
    }

internal fun embedderBrowseItems(candidates: List<HubEmbedderCandidate>, totalRamGb: Double): List<HubBrowseItem> =
    candidates.map { candidate ->
        val hint = HubCompatibleModels.ramHint(candidate.totalBytes, totalRamGb)
        HubBrowseItem(
            key = candidate.id,
            title = candidate.repoId,
            subtitle = "${candidate.dimension}-D · " +
                (if (candidate.multilingual) "multilingual" else "check the model card") +
                " · " + hubMegabytes(candidate.totalBytes),
            ramNote = hint.text,
            heavy = hint.verdict == RamVerdict.Heavy,
            payload = candidate
        )
    }
