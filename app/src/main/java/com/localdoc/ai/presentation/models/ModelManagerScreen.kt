package com.localdoc.ai.presentation.models

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.domain.model.LocalModel
import com.localdoc.ai.presentation.components.ConfirmDeleteDialog
import com.localdoc.ai.presentation.components.RamMonitorBadge
import com.localdoc.ai.presentation.theme.StatusModerate
import com.localdoc.ai.presentation.theme.StatusSafe

@Composable
fun ModelManagerScreen(
    viewModel: ModelManagerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var modelPendingDelete by remember { mutableStateOf<LocalModel?>(null) }

    val ggufPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let(viewModel::onModelUriSelected)
    }

    val onnxPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let(viewModel::importOnnxEmbeddingModel)
    }

    val vocabPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let(viewModel::importEmbeddingVocab)
    }

    LaunchedEffect(state.feedbackMessage) {
        state.feedbackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    // Explicit 6GB RAM safety warning when importing any .gguf > 2.8 GB
    state.pendingConfirmationModel?.let { preview ->
        AlertDialog(
            onDismissRequest = viewModel::cancelOversizedImport,
            icon = { Icon(Icons.Rounded.Warning, contentDescription = null, tint = StatusModerate) },
            title = { Text("RAM Safety Warning") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "'${preview.displayName}' is ${Formatters.formatBytes(preview.fileSizeBytes)}, which exceeds the recommended 2.8 GB safe limit for 6GB RAM devices."
                    )
                    Text(
                        "Architecture: ${preview.architecture} • Quant: ${preview.quantization} • Params: ${Formatters.formatParameterCount(preview.parameterCount)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "LocalDoc AI streams weights via mmap (use_mlock = false), but very large models may still cause slower token speeds or Android Low Memory Killer restarts.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmOversizedImport,
                    colors = ButtonDefaults.buttonColors(containerColor = StatusModerate)
                ) {
                    Text("Import Anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelOversizedImport) {
                    Text("Cancel")
                }
            }
        )
    }

    modelPendingDelete?.let { model ->
        ConfirmDeleteDialog(
            title = "Delete model?",
            message = "Delete '${model.displayName}' (${Formatters.formatBytes(model.fileSizeBytes)}) from app storage? Your original file remains untouched if kept elsewhere.",
            onConfirm = { viewModel.deleteModel(model) },
            onDismiss = { modelPendingDelete = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("Model Manager", fontWeight = FontWeight.Bold) },
                actions = {
                    RamMonitorBadge(
                        snapshot = state.ramSnapshot,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { ggufPicker.launch(arrayOf("*/*")) },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("Import .gguf") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Native engine status banner
            if (!state.llmStatus.nativeLibraryLoaded) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Native llama.cpp engine not linked in this build",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                state.llmStatus.lastError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            // Live copy/import progress
            item {
                AnimatedVisibility(visible = state.importProgress != null) {
                    state.importProgress?.let { prog ->
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(prog.message, style = MaterialTheme.typography.labelLarge)
                                LinearProgressIndicator(
                                    progress = { prog.fraction.coerceIn(0.01f, 1f) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            // Active Runtime Card
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Inference Runtime", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            text = if (state.llmStatus.isModelLoaded) {
                                "Active: ${state.llmStatus.activeModelName} • mmap ON • mlock OFF"
                            } else {
                                "No model currently loaded • Safe 6GB mode (mmap streaming)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.llmStatus.isModelLoaded) StatusSafe else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        state.llmStatus.memoryNotice?.let { notice ->
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusModerate
                            )
                        }
                        state.llmStatus.detectedTemplateName?.let { tmpl ->
                            Text(
                                text = "Auto-detected chat template: $tmpl",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (state.llmStatus.nativeLibraryLoaded && !state.llmStatus.lastError.isNullOrBlank()) {
                            Text(
                                text = state.llmStatus.lastError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (state.llmStatus.isModelLoaded) {
                            Spacer(Modifier.height(2.dp))
                            OutlinedButton(onClick = viewModel::unloadCurrentModel) {
                                Icon(Icons.Rounded.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Unload from RAM")
                            }
                        }
                    }
                }
            }

            // Imported GGUF Models Section
            item {
                Text(
                    "Local GGUF Models (${state.models.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (state.models.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("No .gguf models imported yet", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Tap 'Import .gguf' to pick any Llama, Qwen, Gemma, Phi, or Mistral quantized model. " +
                                    "If your phone has little free RAM (< 1.5 GB), start with an ultra-light Q4_K_M model:\n" +
                                    "• SmolLM2-360M-Instruct (~270 MB)\n" +
                                    "• Qwen2.5-0.5B-Instruct (~400 MB)\n" +
                                    "• Llama-3.2-1B-Instruct (~770 MB)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(state.models, key = { it.id }) { model ->
                    ModelCard(
                        model = model,
                        isLoaded = state.llmStatus.activeModelId == model.id && state.llmStatus.isModelLoaded,
                        isLoading = state.llmStatus.isLoading && state.llmStatus.activeModelId == model.id,
                        onActivate = { viewModel.switchActiveModel(model) },
                        onDelete = { modelPendingDelete = model }
                    )
                }
            }

            // On-Device ONNX Embedding Model Card
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Hub, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("RAG Embedding Model", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = state.embeddingStatus.modelName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.embeddingStatus.isOnnxReady) StatusSafe else StatusModerate
                                )
                            }
                        }
                        Text(
                            text = if (state.embeddingStatus.isOnnxReady) {
                                "ONNX Runtime Mobile active (${state.embeddingStatus.dimension}-d, vocab ${state.embeddingStatus.vocabSize})."
                            } else {
                                "Currently using offline 384-d lexical hash fallback. Import quantized all-MiniLM-L6-v2.onnx + vocab.txt for neural semantic search."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { onnxPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Import .onnx", maxLines = 1)
                            }
                            FilledTonalButton(
                                onClick = { vocabPicker.launch(arrayOf("text/plain", "*/*")) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Import vocab", maxLines = 1)
                            }
                        }
                        if (state.embeddingStatus.isOnnxReady) {
                            OutlinedButton(
                                onClick = viewModel::reindexAllForEmbeddings,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Re-index Library with ONNX")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: LocalModel,
    isLoaded: Boolean,
    isLoading: Boolean,
    onActivate: () -> Unit,
    onDelete: () -> Unit
) {
    val borderColor = when {
        model.isActive || isLoaded -> MaterialTheme.colorScheme.primary
        model.exceeds6GbRamSafeThreshold -> StatusModerate.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(if (model.isActive || isLoaded) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isLoaded) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "Active",
                        tint = StatusSafe,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = model.fileName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete model",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Metadata chips row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MetaPill(Formatters.formatBytes(model.fileSizeBytes))
                MetaPill(model.quantization)
                if (model.parameterCount > 0L) {
                    MetaPill(Formatters.formatParameterCount(model.parameterCount))
                }
                if (model.architecture != "unknown") {
                    MetaPill(model.architecture.replaceFirstChar { it.uppercase() })
                }
            }

            if (model.exceeds6GbRamSafeThreshold) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = StatusModerate.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = StatusModerate, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Exceeds 2.8 GB RAM guideline for 6GB devices",
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusModerate
                        )
                    }
                }
            }

            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (!isLoaded) {
                Button(
                    onClick = onActivate,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Load & Activate Model")
                }
            }
        }
    }
}

@Composable
private fun MetaPill(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}
