package com.shounak.localmeshai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shounak.localmeshai.models.ModelInfo
import com.shounak.localmeshai.models.ModelStatus
import com.shounak.localmeshai.security.Finding
import com.shounak.localmeshai.security.ModelSecurityPrecheck
import com.shounak.localmeshai.security.SecurityExplainer
import com.shounak.localmeshai.security.SecurityReport
import com.shounak.localmeshai.security.Verdict
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Pending pre-download check. Compose state drives [SecurityGateHost]. */
class SecurityGate {
    internal var pendingModel by mutableStateOf<ModelInfo?>(null)
    internal var pendingApproved by mutableStateOf<(() -> Unit)?>(null)
    /** Null while the check is running. */
    internal var report by mutableStateOf<SecurityReport?>(null)

    /** Runs [onApproved] directly for built-in catalog models or resumes; checks custom/user-added models first. */
    fun request(model: ModelInfo, onApproved: () -> Unit) {
        if (!model.isCustom || model.status == ModelStatus.Paused || model.downloadedBytes > 0L) {
            onApproved()
            return
        }
        report = null
        pendingApproved = onApproved
        pendingModel = model
    }

    internal fun dismiss() {
        pendingModel = null
        pendingApproved = null
        report = null
    }
}

val LocalSecurityGate = staticCompositionLocalOf<SecurityGate?> { null }

/** Explainer state shown under the verdict. Not part of the verdict. */
private sealed interface ExplainState {
    object Idle : ExplainState
    object Running : ExplainState
    class Done(val text: String) : ExplainState
    class Failed(val message: String) : ExplainState
}

@Composable
fun SecurityGateHost(
    hazeState: HazeState,
    huggingFaceToken: String,
    models: List<ModelInfo> = emptyList(),
    content: @Composable () -> Unit,
) {
    val gate = remember { SecurityGate() }
    val model = gate.pendingModel
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var explainJob by remember { mutableStateOf<Job?>(null) }
    var explanation by remember { mutableStateOf<ExplainState>(ExplainState.Idle) }
    val explainerModel = SecurityExplainer.findModel(models)

    fun closeDialog() {
        explainJob?.cancel()
        explainJob = null
        explanation = ExplainState.Idle
        gate.dismiss()
    }

    LaunchedEffect(model) {
        val target = model ?: return@LaunchedEffect
        gate.report = runCatching { ModelSecurityPrecheck.run(target, huggingFaceToken) }
            .getOrElse { error ->
                if (error is CancellationException) throw error
                ModelSecurityPrecheck.unavailableReport()
            }
    }

    CompositionLocalProvider(LocalSecurityGate provides gate) {
        content()
    }

    if (model != null) {
        val current = gate.report
        val blocked = current?.verdict == Verdict.Block
        GlassContentDialog(
            onDismissRequest = { closeDialog() },
            hazeState = hazeState,
            title = { Text("Security check") },
            text = {
                SecurityCheckBody(
                    modelName = model.cleanDisplayName,
                    modelFileName = model.fileName,
                    report = current,
                    explainerModelName = explainerModel?.cleanDisplayName,
                    explanation = explanation,
                    onExplain = { report ->
                        explainerModel?.let { target ->
                            explanation = ExplainState.Running
                            explainJob = scope.launch {
                                explanation = try {
                                    val text = SecurityExplainer.explain(context, target, report)
                                    if (text.isBlank()) {
                                        ExplainState.Failed("the model returned no text")
                                    } else {
                                        ExplainState.Done(text)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    ExplainState.Failed(shortMessage(e))
                                }
                            }
                        }
                    },
                )
            },
            confirmButton = {
                GlassActionButton(
                    onClick = {
                        val approved = gate.pendingApproved
                        closeDialog()
                        approved?.invoke()
                    },
                    hazeState = hazeState,
                    enabled = current != null,
                ) {
                    Text(
                        text = if (blocked) "Download anyway" else "Download",
                        color = if (blocked) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
            },
            dismissButton = {
                GlassActionButton(onClick = { closeDialog() }, hazeState = hazeState) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SecurityCheckBody(
    modelName: String,
    modelFileName: String,
    report: SecurityReport?,
    explainerModelName: String?,
    explanation: ExplainState,
    onExplain: (SecurityReport) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = modelName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (modelFileName.isNotBlank() && !modelFileName.equals(modelName, ignoreCase = true)) {
                Text(
                    text = modelFileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (report == null) {
            Text("Checking files before download…")
        } else {
            Text(
                text = verdictLine(report.verdict),
                style = MaterialTheme.typography.titleSmall,
                color = if (report.verdict == Verdict.Block) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            report.findings
                .sortedByDescending { it.severity.ordinal }
                .forEach { finding ->
                    Text(text = findingLine(finding), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            if (explainerModelName != null) {
                when (explanation) {
                    ExplainState.Idle -> com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = { onExplain(report) }) {
                        Text("Explain with $explainerModelName")
                    }
                    ExplainState.Running -> Text(
                        text = "Explaining with $explainerModelName… (your chat model is unloaded while this runs)",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    is ExplainState.Done -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "AI explanation ($explainerModelName) — does not change the verdict",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(text = explanation.text)
                    }
                    is ExplainState.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Explanation unavailable: ${explanation.message}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        com.shounak.localmeshai.utils.SolusGlassTextButton(onClick = { onExplain(report) }) {
                            Text("Try again")
                        }
                    }
                }
            } else {
                Text(
                    text = "Plain-language AI explanations are optional — download a supported small explainer model in Model Manager to enable them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun shortMessage(error: Throwable): String =
    error.message?.lineSequence()?.firstOrNull()?.take(120)?.takeIf { it.isNotBlank() }
        ?: error::class.java.simpleName

private fun verdictLine(verdict: Verdict): String = when (verdict) {
    Verdict.Safe -> "No known risks found by these checks"
    Verdict.Review -> "Review before downloading"
    Verdict.Block -> "Blocked: this download looks unsafe"
}

private fun findingLine(finding: Finding): String =
    "• " + finding.message + (finding.file?.let { " ($it)" } ?: "")
