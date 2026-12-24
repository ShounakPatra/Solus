package com.shounak.localmeshai.ui.screens

import com.shounak.localmeshai.utils.bouncyFocusPop
import androidx.compose.ui.focus.onFocusChanged

import com.shounak.localmeshai.ui.components.AppIcons

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shounak.localmeshai.memory.MemoryCategory
import com.shounak.localmeshai.memory.MemoryEntry
import com.shounak.localmeshai.memory.PersistentMemoryManager
import com.shounak.localmeshai.ui.components.GlassContentDialog
import com.shounak.localmeshai.utils.glassEffect
import com.shounak.localmeshai.utils.LiquidGlassButton
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersistentMemoryDialog(
    memoryManager: PersistentMemoryManager,
    onDismissRequest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val hazeState = remember { HazeState() }
    var memories by remember { mutableStateOf(emptyList<MemoryEntry>()) }
    var storageError by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    var selectedCategoryFilter by remember { mutableStateOf<MemoryCategory?>(null) }
    var newMemoryText by remember { mutableStateOf("") }
    var newMemoryCategory by remember { mutableStateOf(MemoryCategory.FACT) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MemoryEntry>?>(null) }
    var searchEngineLabel by remember { mutableStateOf("Keyword search") }

    suspend fun refresh() {
        memories = withContext(Dispatchers.IO) { memoryManager.getAllMemories() }
        storageError = memoryManager.lastError
    }

    fun mutate(change: () -> Boolean, onSuccess: () -> Unit = {}) {
        if (isWorking) return
        isWorking = true
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { change() }
                if (saved) onSuccess()
                refresh()
                if (!saved && storageError == null) storageError = "Couldn't save this memory change."
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                storageError = error.message ?: "Couldn't update memories."
            } finally {
                isWorking = false
            }
        }
    }

    LaunchedEffect(memoryManager) {
        try {
            refresh()
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            storageError = error.message ?: "Couldn't load memories."
        } finally {
            isWorking = false
        }
    }

    LaunchedEffect(memoryManager) {
        searchEngineLabel = withContext(Dispatchers.IO) { memoryManager.searchEngineLabel() }
    }

    // Debounced memory search: restarts (and cancels the pending lookup) on every keystroke.
    LaunchedEffect(searchQuery, memories) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            searchResults = null
            return@LaunchedEffect
        }
        delay(300)
        searchResults = withContext(Dispatchers.IO) {
            memoryManager.relevantMemories(query, memories, k = memories.size.coerceAtLeast(1))
        }
    }

    com.shounak.localmeshai.ui.components.SolusDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val dialogShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.85f)
                .glassEffect(
                    hazeState = hazeState,
                    shape = dialogShape,
                    blurRadius = 20.dp,
                    tintColor = colors.surfaceContainer,
                    borderAlpha = 0.35f
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "🧠 Persistent Memory",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Facts and instructions remembered across all chats",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LiquidGlassButton(
                        onClick = onDismissRequest,
                        hazeState = hazeState,
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(18.dp),
                        tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Storage Error Banner
                storageError?.let { err ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = colors.errorContainer
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                // Memory search (semantic when the document-search embedder is active, keyword otherwise)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    var memorySearchFocused by remember { mutableStateOf(false) }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .bouncyFocusPop(memorySearchFocused, focusedScale = 1.022f)
                            .onFocusChanged { memorySearchFocused = it.isFocused },
                        singleLine = true,
                        placeholder = {
                            Text(
                                "Search memories",
                                color = colors.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        },
                        trailingIcon = {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = searchQuery.isNotEmpty(),
                                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120)) +
                                    androidx.compose.animation.scaleIn(
                                        initialScale = 0.5f,
                                        animationSpec = androidx.compose.animation.core.spring(
                                            dampingRatio = 0.55f,
                                            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium
                                        )
                                    ),
                                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(100)) +
                                    androidx.compose.animation.scaleOut(targetScale = 0.5f)
                            ) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(AppIcons.Close, contentDescription = "Clear search", tint = colors.onSurfaceVariant)
                                }
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = colors.surfaceContainerLowest,
                            unfocusedContainerColor = colors.surfaceContainerLowest,
                            focusedBorderColor = colors.primary.copy(alpha = 0.65f),
                            unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.40f),
                            cursorColor = colors.primary
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
                    Text(
                        text = searchEngineLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                }

                // Filter Category Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedCategoryFilter == null,
                        onClick = { selectedCategoryFilter = null },
                        label = { Text("All (${memories.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = colors.surfaceContainerLow,
                            labelColor = colors.onSurfaceVariant,
                            selectedContainerColor = colors.primary.copy(alpha = 0.28f),
                            selectedLabelColor = Color.White
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selectedCategoryFilter == null,
                            borderColor = colors.outlineVariant.copy(alpha = 0.50f),
                            selectedBorderColor = colors.primary.copy(alpha = 0.75f),
                            borderWidth = 1.dp
                        )
                    )
                    MemoryCategory.entries.forEach { cat ->
                        val count = memories.count { it.category == cat }
                        val isSelected = selectedCategoryFilter == cat
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedCategoryFilter = if (isSelected) null else cat },
                            label = { Text("${cat.icon} ${cat.displayName} ($count)") },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.surfaceContainerLow,
                                labelColor = colors.onSurfaceVariant,
                                selectedContainerColor = colors.primary.copy(alpha = 0.28f),
                                selectedLabelColor = Color.White
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = colors.outlineVariant.copy(alpha = 0.50f),
                                selectedBorderColor = colors.primary.copy(alpha = 0.75f),
                                borderWidth = 1.dp
                            )
                        )
                    }
                }

                // Add New Memory Input Row
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surfaceContainerLow,
                    border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.40f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newMemoryText,
                                onValueChange = { newMemoryText = it },
                                placeholder = {
                                    Text(
                                        "Add fact or rule (e.g. 'I prefer Kotlin')",
                                        color = colors.onSurfaceVariant.copy(alpha = 0.6f)
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                singleLine = false,
                                maxLines = 2,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = colors.surfaceContainerLowest,
                                    unfocusedContainerColor = colors.surfaceContainerLowest,
                                    focusedBorderColor = colors.primary.copy(alpha = 0.65f),
                                    unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.40f),
                                    cursorColor = colors.primary
                                ),
                                shape = RoundedCornerShape(10.dp)
                            )
                            LiquidGlassButton(
                                onClick = {
                                    if (newMemoryText.isNotBlank()) {
                                        val content = newMemoryText
                                        val category = newMemoryCategory
                                        mutate({ memoryManager.addMemory(content, category) != null }) {
                                            if (newMemoryText == content) newMemoryText = ""
                                        }
                                    }
                                },
                                enabled = !isWorking && newMemoryText.isNotBlank(),
                                hazeState = hazeState,
                                shape = RoundedCornerShape(10.dp),
                                tintColor = if (newMemoryText.isNotBlank()) colors.primary.copy(alpha = 0.25f) else colors.surfaceContainerHighest.copy(alpha = 0.20f),
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(46.dp)
                                    .border(
                                        width = 1.dp,
                                        color = if (newMemoryText.isNotBlank()) colors.primary.copy(alpha = 0.60f) else colors.outlineVariant.copy(alpha = 0.30f),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                            ) {
                                Icon(
                                    imageVector = AppIcons.Add,
                                    contentDescription = "Add memory",
                                    tint = if (newMemoryText.isNotBlank()) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.40f)
                                )
                            }
                        }

                        // Category picker for new memory
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MemoryCategory.entries.forEach { cat ->
                                val isSelected = newMemoryCategory == cat
                                InputChip(
                                    selected = isSelected,
                                    onClick = { newMemoryCategory = cat },
                                    label = { Text("${cat.icon} ${cat.displayName}", style = MaterialTheme.typography.labelSmall) },
                                    colors = InputChipDefaults.inputChipColors(
                                        containerColor = colors.surfaceContainerLowest,
                                        labelColor = colors.onSurfaceVariant,
                                        selectedContainerColor = colors.primary.copy(alpha = 0.28f),
                                        selectedLabelColor = Color.White
                                    ),
                                    border = InputChipDefaults.inputChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = colors.outlineVariant.copy(alpha = 0.35f),
                                        selectedBorderColor = colors.primary.copy(alpha = 0.75f),
                                        borderWidth = 1.dp
                                    )
                                )
                            }
                        }
                    }
                }

                // Filtered Memories List
                val isSearching = searchQuery.isNotBlank()
                val searchedMemories = remember(memories, searchResults, isSearching) {
                    val results = searchResults
                    if (!isSearching || results == null) {
                        memories
                    } else {
                        // Results are ranked by relevance; re-read them from the current list so deleted or toggled entries stay fresh.
                        val byId = memories.associateBy { it.id }
                        results.mapNotNull { byId[it.id] }
                    }
                }
                val displayedMemories = remember(searchedMemories, selectedCategoryFilter) {
                    if (selectedCategoryFilter == null) {
                        searchedMemories
                    } else {
                        searchedMemories.filter { it.category == selectedCategoryFilter }
                    }
                }

                if (displayedMemories.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "🧠",
                                style = MaterialTheme.typography.displaySmall
                            )
                            Text(
                                text = when {
                                    memories.isEmpty() -> "No memories saved yet"
                                    isSearching -> "No memories match this search"
                                    else -> "No memories in this category"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Tell Solus 'Remember that...' in chat or add entries above.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(displayedMemories, key = { it.id }) { memory ->
                            MemoryItemCard(
                                memory = memory,
                                onToggle = { enabled ->
                                    mutate({ memoryManager.toggleMemory(memory.id, enabled) })
                                },
                                onDelete = {
                                    mutate({ memoryManager.deleteMemory(memory.id) })
                                }
                            )
                        }
                    }
                }

                // Footer with Clear All Button
                if (memories.isNotEmpty()) {
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${memories.count { it.isEnabled }} of ${memories.size} active in prompts",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant
                        )
                        LiquidGlassButton(
                            onClick = { showClearConfirmation = true },
                            hazeState = hazeState,
                            modifier = Modifier
                                .height(32.dp)
                                .border(
                                    width = 0.8.dp,
                                    color = colors.error.copy(alpha = 0.40f),
                                    shape = RoundedCornerShape(10.dp)
                                ),
                            shape = RoundedCornerShape(10.dp),
                            tintColor = colors.error.copy(alpha = 0.18f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                AppIcons.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = colors.error
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Clear All",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.error
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirmation) {
        GlassContentDialog(
            onDismissRequest = { showClearConfirmation = false },
            hazeState = hazeState,
            title = { Text("Clear all memories?") },
            text = { Text("This will permanently delete all saved user memories, preferences, and custom instructions.") },
            confirmButton = {
                LiquidGlassButton(
                    onClick = {
                        mutate({
                            memoryManager.clearAllMemories()
                            memoryManager.lastError == null
                        })
                        showClearConfirmation = false
                    },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.9.dp,
                            color = colors.error.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.error.copy(alpha = 0.25f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                ) {
                    Text(
                        "Delete All",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.error
                    )
                }
            },
            dismissButton = {
                LiquidGlassButton(
                    onClick = { showClearConfirmation = false },
                    hazeState = hazeState,
                    modifier = Modifier
                        .height(38.dp)
                        .border(
                            width = 0.8.dp,
                            color = colors.outlineVariant.copy(alpha = 0.50f),
                            shape = RoundedCornerShape(10.dp)
                        ),
                    shape = RoundedCornerShape(10.dp),
                    tintColor = colors.surfaceContainerHighest.copy(alpha = 0.35f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                ) {
                    Text(
                        "Cancel",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        )
    }
}

@Composable
private fun MemoryItemCard(
    memory: MemoryEntry,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(14.dp)
    val isEnabled = memory.isEnabled

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = colors.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (isEnabled) colors.primary.copy(alpha = 0.40f) else colors.outlineVariant.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceContainerHigh.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(memory.category.icon, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text(
                        text = memory.category.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = memory.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isEnabled) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }

            Switch(
                checked = isEnabled,
                onCheckedChange = onToggle,
                modifier = Modifier.scale(0.85f),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = colors.primary,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = colors.onSurfaceVariant.copy(alpha = 0.7f),
                    uncheckedTrackColor = colors.surfaceContainerHighest.copy(alpha = 0.40f),
                    uncheckedBorderColor = colors.outlineVariant.copy(alpha = 0.50f)
                )
            )

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = AppIcons.Delete,
                    contentDescription = "Delete memory",
                    tint = colors.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
