package com.localdoc.ai.presentation.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.DocumentItem
import com.localdoc.ai.domain.model.IndexingStatus
import com.localdoc.ai.presentation.components.ConfirmDeleteDialog
import com.localdoc.ai.presentation.components.FormatBadge
import com.localdoc.ai.presentation.components.RamMonitorBadge
import com.localdoc.ai.presentation.theme.StatusModerate
import com.localdoc.ai.presentation.theme.StatusSafe

private val SUPPORTED_DOC_MIME_TYPES = arrayOf(
    "application/pdf",
    "application/epub+zip",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "text/plain",
    "text/markdown",
    "text/x-markdown",
    "text/csv",
    "text/comma-separated-values",
    "text/html",
    "application/xhtml+xml",
    "application/octet-stream"
)

@Composable
fun LibraryScreen(
    onOpenGeneralChat: () -> Unit,
    onOpenDocumentsChat: (List<Long>) -> Unit,
    onNavigateToModels: () -> Unit,
    onOpenFolderOrganizer: () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var docPendingDelete by remember { mutableStateOf<DocumentItem?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    val documentPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            viewModel.importDocuments(uris)
        }
    }

    LaunchedEffect(state.feedbackMessage) {
        state.feedbackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    docPendingDelete?.let { doc ->
        ConfirmDeleteDialog(
            title = "Remove document?",
            message = "Delete '${doc.title}' and its indexed vectors from LocalDoc AI? Your original file on device storage will not be deleted.",
            onConfirm = { viewModel.deleteDocument(doc.id) },
            onDismiss = { docPendingDelete = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    if (state.multiSelectMode) {
                        Text("${state.selectedDocIdsForChat.size} selected")
                    } else {
                        Column {
                            Text(
                                text = "LocalDoc AI",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (state.llmStatus.isModelLoaded) {
                                    "Model: ${state.llmStatus.activeModelName}"
                                } else {
                                    "100% Offline • No model loaded"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.llmStatus.isModelLoaded) StatusSafe else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    if (state.multiSelectMode) {
                        TextButton(onClick = viewModel::clearSelection) {
                            Text("Clear")
                        }
                    } else {
                        IconButton(onClick = onOpenFolderOrganizer) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.DriveFileMove,
                                contentDescription = "Organize phone folders"
                            )
                        }
                        RamMonitorBadge(
                            snapshot = state.ramSnapshot,
                            modifier = Modifier.padding(end = 10.dp),
                            onClick = onNavigateToModels
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (state.multiSelectMode) {
                ExtendedFloatingActionButton(
                    onClick = {
                        val ids = state.selectedDocIdsForChat.toList()
                        viewModel.clearSelection()
                        onOpenDocumentsChat(ids)
                    },
                    icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                    text = { Text("Chat (${state.selectedDocIdsForChat.size})") }
                )
            } else {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExtendedFloatingActionButton(
                        onClick = onOpenGeneralChat,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        icon = { Icon(Icons.Rounded.Forum, contentDescription = null) },
                        text = { Text("General Chat") }
                    )
                    ExtendedFloatingActionButton(
                        onClick = { documentPickerLauncher.launch(SUPPORTED_DOC_MIME_TYPES) },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("Import") }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Low RAM warning banner if ComponentCallbacks2 fired
            AnimatedVisibility(visible = state.lowRamBanner != null) {
                Surface(
                    color = StatusModerate.copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, StatusModerate.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = StatusModerate, modifier = Modifier.size(18.dp))
                        Text(
                            text = state.lowRamBanner.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = viewModel::dismissLowRamBanner, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Active Engine Prompt Banner when no GGUF model loaded
            if (!state.llmStatus.isModelLoaded && !state.llmStatus.isLoading) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Import a local .gguf model",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Text(
                                text = "Recommended ≤ 2.8 GB (e.g. Q4_K_M 1B–3B) for smooth 6GB RAM performance.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AssistChip(
                            onClick = onNavigateToModels,
                            label = { Text("Models") }
                        )
                    }
                }
            }

            // Search bar
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::onSearchQueryChange,
                placeholder = { Text("Search documents & e-books…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )

            // Format filter chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    FilterChip(
                        selected = state.selectedFormat == null,
                        onClick = { viewModel.onSelectFormat(null) },
                        label = { Text("All (${state.documents.size})") }
                    )
                }
                items(DocumentFormat.entries) { format ->
                    FilterChip(
                        selected = state.selectedFormat == format,
                        onClick = { viewModel.onSelectFormat(format) },
                        label = { Text(format.displayLabel) }
                    )
                }
            }

            if (state.filteredDocuments.isEmpty()) {
                EmptyLibraryPlaceholder(
                    hasAnyDocs = state.documents.isNotEmpty(),
                    onImportClick = { documentPickerLauncher.launch(SUPPORTED_DOC_MIME_TYPES) },
                    onGeneralChatClick = onOpenGeneralChat
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = 156.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            text = "Tip: Long-press documents to select multiple for cross-document chat.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp)
                        )
                    }
                    items(state.filteredDocuments, key = { it.id }) { doc ->
                        DocumentCard(
                            doc = doc,
                            isSelected = doc.id in state.selectedDocIdsForChat,
                            multiSelectMode = state.multiSelectMode,
                            onClick = {
                                if (state.multiSelectMode) {
                                    viewModel.toggleDocumentSelection(doc.id)
                                } else {
                                    onOpenDocumentsChat(listOf(doc.id))
                                }
                            },
                            onLongClick = { viewModel.toggleDocumentSelection(doc.id) },
                            onCancel = { viewModel.cancelIndexing(doc.id) },
                            onRetry = { viewModel.retryIndexing(doc.id) },
                            onDelete = { docPendingDelete = doc }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocumentCard(
    doc: DocumentItem,
    isSelected: Boolean,
    multiSelectMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor)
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
                if (multiSelectMode && isSelected) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                FormatBadge(format = doc.format)
                Text(
                    text = doc.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = Formatters.formatBytes(doc.fileSizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (doc.pageCount > 0) {
                    Text(
                        text = "• ${doc.pageCount} pages",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (doc.chunkCount > 0) {
                    Text(
                        text = "• ${doc.chunkCount} chunks",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (doc.ocrPagesCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "OCR ${doc.ocrPagesCount}p",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            when (doc.status) {
                IndexingStatus.PENDING,
                IndexingStatus.INDEXING,
                IndexingStatus.PAUSED_LOW_MEMORY -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { doc.indexingProgress.coerceIn(0.02f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = doc.indexingStage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (doc.status == IndexingStatus.PAUSED_LOW_MEMORY) StatusModerate else MaterialTheme.colorScheme.primary
                            )
                            TextButton(
                                onClick = onCancel,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Text("Cancel", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                IndexingStatus.FAILED, IndexingStatus.CANCELLED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = doc.errorMessage ?: doc.indexingStage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onRetry, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Retry indexing")
                        }
                    }
                }

                IndexingStatus.COMPLETED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = doc.embeddingBackend.ifBlank { "Indexed locally" },
                            style = MaterialTheme.typography.labelSmall,
                            color = StatusSafe
                        )
                        Text(
                            text = Formatters.formatRelativeAge(doc.lastOpenedAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryPlaceholder(
    hasAnyDocs: Boolean,
    onImportClick: () -> Unit,
    onGeneralChatClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            )
            Text(
                text = if (hasAnyDocs) "No matching documents" else "Your offline library is empty",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (hasAnyDocs) {
                    "Try clearing your search query or selecting a different format filter."
                } else {
                    "Import PDF (including scanned OCR), EPUB, DOCX, TXT, Markdown, CSV, or HTML files — or jump straight into General Chat offline."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!hasAnyDocs) {
                Spacer(Modifier.height(4.dp))
                Button(onClick = onImportClick) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("Import Document or E-Book")
                }
                OutlinedButton(onClick = onGeneralChatClick) {
                    Icon(Icons.Rounded.Forum, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("Start General Chat")
                }
            }
        }
    }
}
