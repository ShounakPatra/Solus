package com.shounak.localmeshai.features

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.ui.components.AppIcons
import com.shounak.localmeshai.ui.components.SolusDialog
import com.shounak.localmeshai.ui.components.SolusExpandableSection
import com.shounak.localmeshai.utils.AppSettings
import com.shounak.localmeshai.utils.SolusGlassFilledButton
import com.shounak.localmeshai.utils.SolusGlassOutlinedButton
import com.shounak.localmeshai.utils.SolusGlassTextButton
import com.shounak.localmeshai.utils.bouncyFocusPop
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.liquidGlassTap
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Reusable multi-step workflow recipe that launches directly into Chat with structured steps.
 */
data class WorkflowTemplate(
    val id: String,
    val title: String,
    val description: String,
    val category: String,
    val steps: List<String>,
    val promptTemplate: String,
    val requiresTools: Boolean = true,
    val requiresWebSearch: Boolean = false,
    val requiresRag: Boolean = false,
    val isBuiltIn: Boolean = false,
    val isPinned: Boolean = false,
    val runCount: Int = 0,
    val lastRunEpochMs: Long = 0L
) {
    fun buildChatPrompt(): String {
        val header = buildString {
            appendLine("## Workflow: $title")
            if (steps.isNotEmpty()) {
                appendLine("Follow these steps in order:")
                steps.forEachIndexed { idx, step ->
                    appendLine("${idx + 1}. $step")
                }
                appendLine()
            }
            append(promptTemplate.trim())
        }
        return header.trim()
    }
}

data class PendingWorkflowLaunch(
    val id: Long,
    val title: String,
    val prompt: String
)

object WorkflowCatalog {
    val categories = listOf("All", "Pinned", "Research", "Coding", "Documents", "Planning", "Reasoning", "Custom")

    val builtIns: List<WorkflowTemplate> = listOf(
        WorkflowTemplate(
            id = "builtin_deep_research",
            title = "Deep Research & Verify",
            description = "Break a topic into sub-questions, verify facts with tools, and produce a concise cited brief.",
            category = "Research",
            steps = listOf(
                "Decompose the question into 3–5 concrete sub-questions.",
                "Gather and cross-check key facts, dates, and numbers using available tools.",
                "Flag uncertainties or conflicting claims explicitly.",
                "Deliver an executive summary followed by key bullet points."
            ),
            promptTemplate = "Topic to research: [enter your topic or question here]\n\nOutput format: Executive Summary, Verified Findings, Caveats & Unknowns, Next Questions.",
            requiresTools = true,
            requiresWebSearch = true,
            isBuiltIn = true,
            isPinned = true
        ),
        WorkflowTemplate(
            id = "builtin_code_review",
            title = "Code Review & Fix Plan",
            description = "Audit code for bugs, security risks, and edge cases, then propose a minimal patch plan.",
            category = "Coding",
            steps = listOf(
                "Inspect the snippet for logic bugs, null/bounds safety, and concurrency issues.",
                "Check security, validation, and resource cleanup.",
                "Rank findings by severity (Critical, High, Medium, Low).",
                "Provide exact minimal fix snippets and quick verification steps."
            ),
            promptTemplate = "Review this code:\n```\n[paste your code or diff here]\n```\n\nFocus on real bugs and clean, minimal fixes.",
            requiresTools = false,
            isBuiltIn = true,
            isPinned = true
        ),
        WorkflowTemplate(
            id = "builtin_document_digest",
            title = "Document Digest (RAG)",
            description = "Query your local Knowledge Base to extract summaries, dates, numbers, and action items.",
            category = "Documents",
            steps = listOf(
                "Search indexed local documents for relevant passages.",
                "Extract key dates, metrics, obligations, and decisions.",
                "Note any gaps or contradictions across documents.",
                "Summarize into concise takeaways and an action checklist."
            ),
            promptTemplate = "Search my Knowledge Base for: [topic, project, or document name]\n\nReturn: Executive Summary, Key Facts & Dates, Contradictions/Gaps, Action Items.",
            requiresTools = true,
            requiresRag = true,
            isBuiltIn = true
        ),
        WorkflowTemplate(
            id = "builtin_daily_plan",
            title = "Daily Planning Brief",
            description = "Check current date/time, prioritize your top 3 outcomes, and build a focused time-blocked schedule.",
            category = "Planning",
            steps = listOf(
                "Check the current local date and time.",
                "Sort tasks by impact, urgency, and effort.",
                "Pick the top 3 must-win outcomes for today.",
                "Draft a realistic time-blocked plan with buffer time."
            ),
            promptTemplate = "Here are my tasks and constraints for today:\n- [list tasks, deadlines, and available hours]\n\nBuild a realistic schedule with top 3 priorities and quick wins.",
            requiresTools = true,
            isBuiltIn = true
        ),
        WorkflowTemplate(
            id = "builtin_fact_math_check",
            title = "Fact & Math Double-Check",
            description = "Verify calculations with the calculator tool, audit unit conversions, and catch hidden assumptions.",
            category = "Reasoning",
            steps = listOf(
                "List every claim, formula, and numerical assumption.",
                "Recompute all arithmetic independently using the calculator tool.",
                "Check unit conversions and order-of-magnitude sanity.",
                "Report Verdict (Correct / Needs Fix) with exact corrected numbers."
            ),
            promptTemplate = "Double-check these calculations and claims:\n[paste numbers, estimates, or reasoning here]",
            requiresTools = true,
            isBuiltIn = true
        ),
        WorkflowTemplate(
            id = "builtin_decision_matrix",
            title = "Decision Matrix",
            description = "Compare options against weighted criteria, assess risks & reversibility, and recommend a choice.",
            category = "Reasoning",
            steps = listOf(
                "Clarify the decision goal and non-negotiable constraints.",
                "Define 4–6 weighted criteria summing to 100%.",
                "Score each option transparently in a compact table.",
                "Evaluate downsides/reversibility and give a clear recommendation."
            ),
            promptTemplate = "Help me decide between:\n- Option A: [describe]\n- Option B: [describe]\n\nContext & constraints: [budget, timeline, priorities]",
            requiresTools = false,
            isBuiltIn = true
        )
    )
}

object WorkflowCodec {
    fun encodeCustom(items: List<WorkflowTemplate>): String {
        val arr = JSONArray()
        items.filter { !it.isBuiltIn }.forEach { arr.put(encodeOne(it)) }
        return arr.toString()
    }

    fun decodeCustom(raw: String): List<WorkflowTemplate> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val title = obj.optString("title").trim()
                    val prompt = obj.optString("promptTemplate").trim()
                    if (id.isEmpty() || title.isEmpty() || prompt.isEmpty()) continue
                    val stepsArr = obj.optJSONArray("steps")
                    val steps = buildList {
                        if (stepsArr != null) {
                            for (s in 0 until stepsArr.length()) {
                                val text = stepsArr.optString(s).trim()
                                if (text.isNotEmpty()) add(text)
                            }
                        }
                    }
                    add(
                        WorkflowTemplate(
                            id = id,
                            title = title,
                            description = obj.optString("description").trim(),
                            category = obj.optString("category", "Custom").ifBlank { "Custom" },
                            steps = steps,
                            promptTemplate = prompt,
                            requiresTools = obj.optBoolean("requiresTools", true),
                            requiresWebSearch = obj.optBoolean("requiresWebSearch", false),
                            requiresRag = obj.optBoolean("requiresRag", false),
                            isBuiltIn = false,
                            isPinned = obj.optBoolean("isPinned", false),
                            runCount = obj.optInt("runCount", 0).coerceAtLeast(0),
                            lastRunEpochMs = obj.optLong("lastRunEpochMs", 0L).coerceAtLeast(0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeBuiltInMeta(items: List<WorkflowTemplate>): String {
        val obj = JSONObject()
        items.filter { it.isBuiltIn }.forEach { wf ->
            obj.put(
                wf.id,
                JSONObject()
                    .put("isPinned", wf.isPinned)
                    .put("runCount", wf.runCount)
                    .put("lastRunEpochMs", wf.lastRunEpochMs)
            )
        }
        return obj.toString()
    }

    fun applyBuiltInMeta(builtIns: List<WorkflowTemplate>, raw: String): List<WorkflowTemplate> {
        if (raw.isBlank()) return builtIns
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return builtIns
        return builtIns.map { wf ->
            val meta = root.optJSONObject(wf.id) ?: return@map wf
            wf.copy(
                isPinned = meta.optBoolean("isPinned", wf.isPinned),
                runCount = meta.optInt("runCount", wf.runCount).coerceAtLeast(0),
                lastRunEpochMs = meta.optLong("lastRunEpochMs", wf.lastRunEpochMs).coerceAtLeast(0L)
            )
        }
    }

    private fun encodeOne(wf: WorkflowTemplate): JSONObject = JSONObject().apply {
        put("id", wf.id)
        put("title", wf.title)
        put("description", wf.description)
        put("category", wf.category)
        put("steps", JSONArray(wf.steps))
        put("promptTemplate", wf.promptTemplate)
        put("requiresTools", wf.requiresTools)
        put("requiresWebSearch", wf.requiresWebSearch)
        put("requiresRag", wf.requiresRag)
        put("isPinned", wf.isPinned)
        put("runCount", wf.runCount)
        put("lastRunEpochMs", wf.lastRunEpochMs)
    }
}

class WorkflowStore internal constructor(private val prefs: SharedPreferences) {
    private val _workflows = MutableStateFlow(loadAll())
    val workflows: StateFlow<List<WorkflowTemplate>> = _workflows.asStateFlow()

    private fun loadAll(): List<WorkflowTemplate> {
        val builtIns = WorkflowCodec.applyBuiltInMeta(
            WorkflowCatalog.builtIns,
            prefs.getString(KEY_BUILTIN_META, "").orEmpty()
        )
        val custom = WorkflowCodec.decodeCustom(prefs.getString(KEY_CUSTOM_WORKFLOWS, "[]").orEmpty())
        return sort(builtIns + custom)
    }

    private fun sort(list: List<WorkflowTemplate>): List<WorkflowTemplate> =
        list.sortedWith(
            compareByDescending<WorkflowTemplate> { it.isPinned }
                .thenByDescending { it.lastRunEpochMs }
                .thenBy { it.isBuiltIn.not() }
                .thenBy { it.title.lowercase() }
        )

    @Synchronized
    private fun save(list: List<WorkflowTemplate>) {
        val sorted = sort(list)
        prefs.edit()
            .putString(KEY_CUSTOM_WORKFLOWS, WorkflowCodec.encodeCustom(sorted))
            .putString(KEY_BUILTIN_META, WorkflowCodec.encodeBuiltInMeta(sorted))
            .apply()
        _workflows.value = sorted
    }

    @Synchronized
    fun addOrUpdate(workflow: WorkflowTemplate) {
        val current = _workflows.value
        val existingIdx = current.indexOfFirst { it.id == workflow.id }
        val updated = if (existingIdx >= 0) {
            current.toMutableList().apply { set(existingIdx, workflow) }
        } else {
            current + workflow
        }
        save(updated)
    }

    @Synchronized
    fun delete(id: String) {
        val target = _workflows.value.firstOrNull { it.id == id } ?: return
        if (target.isBuiltIn) return
        save(_workflows.value.filterNot { it.id == id })
    }

    @Synchronized
    fun togglePin(id: String) {
        save(_workflows.value.map { if (it.id == id) it.copy(isPinned = !it.isPinned) else it })
    }

    fun duplicate(source: WorkflowTemplate): WorkflowTemplate {
        val copy = source.copy(
            id = "wf_" + UUID.randomUUID().toString().replace("-", "").take(12),
            title = "${source.title} (Copy)",
            category = source.category.ifBlank { "Custom" },
            isBuiltIn = false,
            isPinned = false,
            runCount = 0,
            lastRunEpochMs = 0L
        )
        addOrUpdate(copy)
        return copy
    }

    @Synchronized
    fun recordRun(id: String) {
        val now = System.currentTimeMillis()
        save(_workflows.value.map {
            if (it.id == id) it.copy(runCount = it.runCount + 1, lastRunEpochMs = now) else it
        })
    }

    companion object {
        private const val PREFS_NAME = "solus_workflows"
        private const val KEY_CUSTOM_WORKFLOWS = "custom_workflows_json"
        private const val KEY_BUILTIN_META = "builtin_meta_json"

        @Volatile
        private var instance: WorkflowStore? = null

        fun getInstance(context: Context): WorkflowStore =
            instance ?: synchronized(this) {
                instance ?: WorkflowStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkflowsSubmenuContent(
    hazeState: HazeState,
    onRunWorkflow: (WorkflowTemplate) -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { WorkflowStore.getInstance(context) }
    val appSettings = remember(context) { AppSettings.getInstance(context) }
    val settingsData by appSettings.settings.collectAsState()
    val workflows by store.workflows.collectAsState()
    val colors = MaterialTheme.colorScheme
    val accent = Color(0xFFAB47BC)
    val accentLight = Color(0xFFCE93D8)
    val reduceMotion = LocalWorkspaceVisuals.current.reduceMotion

    var query by remember { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var editorTarget by remember { mutableStateOf<WorkflowTemplate?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var deleteConfirmTarget by remember { mutableStateOf<WorkflowTemplate?>(null) }

    val filtered = remember(workflows, query, selectedCategory) {
        workflows.filter { wf ->
            val catOk = when (selectedCategory) {
                "All" -> true
                "Pinned" -> wf.isPinned
                "Custom" -> !wf.isBuiltIn
                else -> wf.category.equals(selectedCategory, ignoreCase = true)
            }
            val qOk = query.isBlank() ||
                wf.title.contains(query, ignoreCase = true) ||
                wf.description.contains(query, ignoreCase = true) ||
                wf.category.contains(query, ignoreCase = true) ||
                wf.steps.any { it.contains(query, ignoreCase = true) }
            catOk && qOk
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Overview & Quick Actions Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(20.dp),
                    blurRadius = 24.dp,
                    tintColor = colors.surfaceContainerHigh.copy(alpha = 0.55f),
                    borderAlpha = 0.35f
                )
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.AccountTree,
                            contentDescription = null,
                            tint = accentLight,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Workflows",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color(0xFF22C55E).copy(alpha = 0.18f),
                                border = BorderStroke(0.8.dp, Color(0xFF22C55E).copy(alpha = 0.48f))
                            ) {
                                Text(
                                    text = "${workflows.size} READY",
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.6.sp),
                                    color = Color(0xFF86EFAC),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Text(
                            text = "One-tap multi-step prompt pipelines saved offline on your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }

                // Search bar with bouncy focus animation
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search workflows or steps...", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = { Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        AnimatedVisibility(
                            visible = query.isNotEmpty(),
                            enter = fadeIn() + scaleIn(spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)),
                            exit = fadeOut() + scaleOut()
                        ) {
                            val clearInteraction = remember { MutableInteractionSource() }
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "Clear search",
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .liquidGlassTap(clearInteraction, CircleShape)
                                    .clickable(interactionSource = clearInteraction, indication = null, onClick = { query = "" })
                            )
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accentLight.copy(alpha = 0.7f),
                        unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { searchFocused = it.isFocused }
                        .bouncyFocusPop(searchFocused)
                )

                // Category filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WorkflowCatalog.categories.forEach { cat ->
                        val active = selectedCategory == cat
                        val chipInteraction = remember(cat) { MutableInteractionSource() }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) accent.copy(alpha = 0.24f) else colors.surfaceContainer.copy(alpha = 0.45f),
                            border = BorderStroke(
                                0.8.dp,
                                if (active) accentLight.copy(alpha = 0.65f) else colors.outlineVariant.copy(alpha = 0.28f)
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .liquidGlassTap(chipInteraction, RoundedCornerShape(12.dp))
                                .clickable(interactionSource = chipInteraction, indication = null, onClick = { selectedCategory = cat })
                        ) {
                            Text(
                                text = cat,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) accentLight else colors.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                SolusGlassFilledButton(
                    onClick = {
                        editorTarget = null
                        showEditor = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Create Custom Workflow", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(18.dp),
                        blurRadius = 18.dp,
                        tintColor = colors.surfaceContainer.copy(alpha = 0.45f),
                        borderAlpha = 0.25f
                    )
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No workflows match your filter. Try clearing the search or create a custom workflow.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }

        filtered.forEach { wf ->
            val expanded = expandedId == wf.id
            val chevronRotation by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = if (reduceMotion) androidx.compose.animation.core.snap()
                else spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                label = "workflow_chevron_${wf.id}"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(18.dp),
                        blurRadius = 20.dp,
                        tintColor = colors.surfaceContainerHigh.copy(alpha = 0.50f),
                        borderAlpha = if (expanded) 0.48f else 0.30f
                    )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val headerInteraction = remember(wf.id) { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassTap(headerInteraction, RoundedCornerShape(18.dp))
                            .clickable(
                                interactionSource = headerInteraction,
                                indication = null,
                                onClick = { expandedId = if (expanded) null else wf.id }
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = wf.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (wf.isPinned) {
                                    Icon(
                                        imageVector = AppIcons.Pin,
                                        contentDescription = "Pinned",
                                        tint = Color(0xFFFACC15),
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Text(
                                text = wf.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = if (expanded) 4 else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                WorkflowPill(wf.category, accentLight, accent.copy(alpha = 0.16f))
                                if (!wf.isBuiltIn) {
                                    WorkflowPill("Custom", Color(0xFF7DD3FC), Color(0xFF0EA5E9).copy(alpha = 0.16f))
                                }
                                if (wf.requiresTools) {
                                    WorkflowPill("Tools", Color(0xFF86EFAC), Color(0xFF22C55E).copy(alpha = 0.14f))
                                }
                                if (wf.requiresWebSearch) {
                                    WorkflowPill("Web Search", Color(0xFFC4B5FD), Color(0xFF8B5CF6).copy(alpha = 0.16f))
                                }
                                if (wf.requiresRag) {
                                    WorkflowPill("RAG Docs", Color(0xFF67E8F9), Color(0xFF06B6D4).copy(alpha = 0.16f))
                                }
                                if (wf.runCount > 0) {
                                    WorkflowPill("Ran ${wf.runCount}×", colors.onSurfaceVariant, colors.surfaceContainer.copy(alpha = 0.55f))
                                }
                            }
                        }
                        Icon(
                            imageVector = AppIcons.ExpandMore,
                            contentDescription = if (expanded) "Collapse" else "Expand",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer { rotationZ = chevronRotation }
                        )
                    }

                    SolusExpandableSection(expanded = expanded, reduceMotion = reduceMotion) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.25f), thickness = 0.7.dp)
                            if (wf.steps.isNotEmpty()) {
                                Text(
                                    text = "Pipeline Steps",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface
                                )
                                wf.steps.forEachIndexed { idx, step ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(20.dp)
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = 0.20f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                fontWeight = FontWeight.Bold,
                                                color = accentLight
                                            )
                                        }
                                        Text(
                                            text = step,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SolusGlassFilledButton(
                                    onClick = {
                                        store.recordRun(wf.id)
                                        if (wf.requiresTools && !settingsData.enableToolCalling) {
                                            appSettings.updateSettings { it.copy(enableToolCalling = true) }
                                        }
                                        if (wf.requiresWebSearch && !settingsData.enableWebSearch) {
                                            Toast.makeText(
                                                context,
                                                "Tip: enable Web Search in Settings for live web verification.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else if (wf.requiresRag && !settingsData.enableRag) {
                                            Toast.makeText(
                                                context,
                                                "Tip: enable Knowledge Base (RAG) to search your local docs.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        onRunWorkflow(wf)
                                    }
                                ) {
                                    Icon(AppIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Run in Chat")
                                }

                                SolusGlassOutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText(wf.title, wf.buildChatPrompt()))
                                        Toast.makeText(context, "Workflow copied", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("Copy")
                                }

                                SolusGlassOutlinedButton(onClick = { store.togglePin(wf.id) }) {
                                    Text(if (wf.isPinned) "Unpin" else "Pin")
                                }

                                SolusGlassOutlinedButton(
                                    onClick = {
                                        val copy = store.duplicate(wf)
                                        expandedId = copy.id
                                        Toast.makeText(context, "Duplicated to custom workflows", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text("Duplicate")
                                }

                                if (!wf.isBuiltIn) {
                                    SolusGlassOutlinedButton(
                                        onClick = {
                                            editorTarget = wf
                                            showEditor = true
                                        }
                                    ) {
                                        Text("Edit")
                                    }
                                    SolusGlassTextButton(onClick = { deleteConfirmTarget = wf }) {
                                        Text("Delete", color = colors.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(28.dp))
    }

    if (showEditor) {
        WorkflowEditorDialog(
            hazeState = hazeState,
            initial = editorTarget,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                store.addOrUpdate(saved)
                expandedId = saved.id
                showEditor = false
                Toast.makeText(
                    context,
                    if (editorTarget == null) "Workflow created" else "Workflow updated",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    deleteConfirmTarget?.let { target ->
        SolusDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .glassEffect(
                        hazeState = hazeState,
                        shape = RoundedCornerShape(22.dp),
                        blurRadius = 24.dp,
                        tintColor = colors.surfaceContainerHigh.copy(alpha = 0.85f),
                        borderAlpha = 0.4f
                    )
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Delete workflow?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Remove \"${target.title}\" permanently from your custom workflows?",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        SolusGlassTextButton(onClick = { deleteConfirmTarget = null }) {
                            Text("Cancel")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        SolusGlassFilledButton(
                            onClick = {
                                store.delete(target.id)
                                if (expandedId == target.id) expandedId = null
                                deleteConfirmTarget = null
                            }
                        ) {
                            Text("Delete")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkflowPill(label: String, textColor: Color, bgColor: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun WorkflowEditorDialog(
    hazeState: HazeState,
    initial: WorkflowTemplate?,
    onDismiss: () -> Unit,
    onSave: (WorkflowTemplate) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
    var description by remember(initial) { mutableStateOf(initial?.description.orEmpty()) }
    var category by remember(initial) { mutableStateOf(initial?.category ?: "Custom") }
    var stepsText by remember(initial) { mutableStateOf(initial?.steps?.joinToString("\n").orEmpty()) }
    var promptTemplate by remember(initial) { mutableStateOf(initial?.promptTemplate.orEmpty()) }
    var requiresTools by remember(initial) { mutableStateOf(initial?.requiresTools ?: true) }
    var requiresWebSearch by remember(initial) { mutableStateOf(initial?.requiresWebSearch ?: false) }
    var requiresRag by remember(initial) { mutableStateOf(initial?.requiresRag ?: false) }
    var error by remember { mutableStateOf<String?>(null) }

    val editableCategories = remember { listOf("Custom", "Research", "Coding", "Documents", "Planning", "Reasoning") }

    SolusDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .heightIn(max = 640.dp)
                .glassEffect(
                    hazeState = hazeState,
                    shape = RoundedCornerShape(24.dp),
                    blurRadius = 26.dp,
                    tintColor = colors.surfaceContainerHigh.copy(alpha = 0.88f),
                    borderAlpha = 0.42f
                )
                .padding(20.dp)
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (initial == null) "New Custom Workflow" else "Edit Workflow",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; error = null },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Short description") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Category", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    editableCategories.forEach { cat ->
                        val active = category == cat
                        val catInteraction = remember(cat) { MutableInteractionSource() }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) Color(0xFFAB47BC).copy(alpha = 0.28f) else colors.surfaceContainer.copy(alpha = 0.5f),
                            border = BorderStroke(
                                0.8.dp,
                                if (active) Color(0xFFCE93D8) else colors.outlineVariant.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .liquidGlassTap(catInteraction, RoundedCornerShape(10.dp))
                                .clickable(interactionSource = catInteraction, indication = null, onClick = { category = cat })
                        ) {
                            Text(
                                text = cat,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = stepsText,
                    onValueChange = { stepsText = it },
                    label = { Text("Steps (one per line)") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = promptTemplate,
                    onValueChange = { promptTemplate = it; error = null },
                    label = { Text("Prompt template") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Uses built-in tools", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = requiresTools, onCheckedChange = { requiresTools = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tag as Web Search", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = requiresWebSearch, onCheckedChange = { requiresWebSearch = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tag as Knowledge Base (RAG)", style = MaterialTheme.typography.bodySmall)
                    Switch(checked = requiresRag, onCheckedChange = { requiresRag = it })
                }
                error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    SolusGlassTextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(modifier = Modifier.width(8.dp))
                    SolusGlassFilledButton(
                        onClick = {
                            val cleanTitle = title.trim()
                            val cleanPrompt = promptTemplate.trim()
                            if (cleanTitle.isEmpty()) {
                                error = "Please enter a workflow title."
                                return@SolusGlassFilledButton
                            }
                            if (cleanPrompt.isEmpty()) {
                                error = "Please enter a prompt template."
                                return@SolusGlassFilledButton
                            }
                            val steps = stepsText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                            onSave(
                                WorkflowTemplate(
                                    id = initial?.id ?: ("wf_" + UUID.randomUUID().toString().replace("-", "").take(12)),
                                    title = cleanTitle,
                                    description = description.trim().ifBlank { "Custom multi-step Solus workflow." },
                                    category = category,
                                    steps = steps,
                                    promptTemplate = cleanPrompt,
                                    requiresTools = requiresTools,
                                    requiresWebSearch = requiresWebSearch,
                                    requiresRag = requiresRag,
                                    isBuiltIn = false,
                                    isPinned = initial?.isPinned ?: false,
                                    runCount = initial?.runCount ?: 0,
                                    lastRunEpochMs = initial?.lastRunEpochMs ?: 0L
                                )
                            )
                        }
                    ) {
                        Text(if (initial == null) "Save" else "Update")
                    }
                }
            }
        }
    }
}
