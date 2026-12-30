package com.localdoc.ai.presentation.reader

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Summarize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.localdoc.ai.core.storage.ExportManager
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatMode
import com.localdoc.ai.domain.model.ChatSession
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.DocumentItem
import com.localdoc.ai.domain.model.DocumentPage
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.model.SummaryMode
import com.localdoc.ai.presentation.components.CitationBottomSheet
import com.localdoc.ai.presentation.components.FormatBadge
import com.localdoc.ai.presentation.components.MarkdownContent
import com.localdoc.ai.presentation.components.RamMonitorBadge
import kotlinx.coroutines.launch
import java.util.Locale

private val GENERAL_STARTER_PROMPTS = listOf(
    "Explain quantum computing simply",
    "Write a concise Python CSV parser",
    "Help me draft a polite email",
    "Brainstorm 5 weekend project ideas"
)

@Composable
fun ReaderChatScreen(
    onBack: () -> Unit,
    onNavigateToModels: () -> Unit,
    viewModel: ReaderChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val exportManager = remember { ExportManager(context) }

    var showExportMenu by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var sessionPendingRename by remember { mutableStateOf<ChatSession?>(null) }

    val isGeneralMode = state.chatMode == ChatMode.GENERAL
    val config = LocalConfiguration.current
    val isWideSplit = !isGeneralMode && (
        config.screenWidthDp >= 720 ||
            (config.orientation == Configuration.ORIENTATION_LANDSCAPE && config.screenWidthDp >= 600)
        )

    LaunchedEffect(state.exportFeedback, state.exportedShareFile) {
        state.exportFeedback?.let { msg ->
            snackbarHostState.showSnackbar(msg)
        }
        state.exportedShareFile?.let { (file, mime) ->
            runCatching {
                val shareIntent = exportManager.buildShareIntent(file, mime)
                context.startActivity(android.content.Intent.createChooser(shareIntent, "Share export"))
            }
        }
        if (state.exportFeedback != null || state.exportedShareFile != null) {
            viewModel.clearExportFeedback()
        }
    }

    state.activeCitation?.let { citation ->
        CitationBottomSheet(
            citation = citation,
            onDismiss = viewModel::dismissCitation,
            onJumpToPage = viewModel::jumpToPage
        )
    }

    sessionPendingRename?.let { target ->
        RenameSessionDialog(
            currentTitle = target.title,
            onConfirm = { newTitle ->
                viewModel.renameSession(target.id, newTitle)
                sessionPendingRename = null
            },
            onDismiss = { sessionPendingRename = null }
        )
    }

    if (showHistorySheet) {
        ChatHistorySheet(
            sessions = state.allSessions,
            activeSessionId = state.activeSession?.id,
            onSelect = {
                viewModel.openSession(it)
                showHistorySheet = false
            },
            onNewChat = {
                viewModel.startNewSession()
                showHistorySheet = false
            },
            onRename = { session ->
                sessionPendingRename = session
            },
            onDelete = viewModel::deleteSession,
            onDismiss = { showHistorySheet = false }
        )
    }

    val handleCopy: (String) -> Unit = { text ->
        clipboardManager.setText(AnnotatedString(text))
        coroutineScope.launch {
            snackbarHostState.showSnackbar("Response copied to clipboard")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (isGeneralMode) {
                                state.activeSession?.title ?: "General Chat"
                            } else {
                                when (state.documents.size) {
                                    0 -> state.activeSession?.title ?: "Document Chat"
                                    1 -> state.documents.first().title
                                    else -> "${state.documents.size} Documents"
                                }
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ChatModeBadge(
                                isGeneralMode = isGeneralMode,
                                onlineToolsEnabled = state.onlineToolsEnabled && state.agentToolsEnabled
                            )
                            state.llmStatus.detectedTemplateName?.let { tmpl ->
                                Text(
                                    text = tmpl,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                },
                actions = {
                    RamMonitorBadge(
                        snapshot = state.ramSnapshot,
                        onClick = onNavigateToModels
                    )
                    IconButton(onClick = viewModel::startNewSession) {
                        Icon(Icons.Rounded.AddComment, contentDescription = "New chat")
                    }
                    IconButton(onClick = { showHistorySheet = true }) {
                        Icon(Icons.Rounded.History, contentDescription = "Chat history")
                    }
                    Box {
                        IconButton(onClick = { showExportMenu = true }) {
                            Icon(Icons.Rounded.Download, contentDescription = "Export")
                        }
                        DropdownMenu(
                            expanded = showExportMenu,
                            onDismissRequest = { showExportMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Export Markdown (.md)") },
                                leadingIcon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                                onClick = {
                                    showExportMenu = false
                                    viewModel.exportMarkdown()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Export PDF (.pdf)") },
                                leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, contentDescription = null) },
                                onClick = {
                                    showExportMenu = false
                                    viewModel.exportPdf()
                                }
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
        ) {
            if (isGeneralMode) {
                AiChatPane(
                    isGeneralMode = true,
                    messages = state.messages,
                    inputText = state.inputText,
                    isGenerating = state.isGenerating,
                    modelLoaded = state.llmStatus.isModelLoaded,
                    onInputChange = viewModel::onInputChange,
                    onSend = viewModel::sendQuestion,
                    onQuickPrompt = viewModel::sendQuickPrompt,
                    onStop = viewModel::stopGeneration,
                    onSummaryClick = viewModel::runSummary,
                    onCitationClick = viewModel::openCitation,
                    onCopyMessage = handleCopy,
                    onNavigateToModels = onNavigateToModels,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (isWideSplit) {
                Row(modifier = Modifier.fillMaxSize()) {
                    DocumentReaderPane(
                        documents = state.documents,
                        activeDocId = state.activeReaderDocumentId,
                        pages = state.pages,
                        targetPageNumber = state.targetPageNumber,
                        onSelectDoc = viewModel::selectReaderDocument,
                        onTargetPageConsumed = viewModel::clearTargetPage,
                        modifier = Modifier
                            .weight(0.46f)
                            .fillMaxHeight()
                    )
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    AiChatPane(
                        isGeneralMode = false,
                        messages = state.messages,
                        inputText = state.inputText,
                        isGenerating = state.isGenerating,
                        modelLoaded = state.llmStatus.isModelLoaded,
                        onInputChange = viewModel::onInputChange,
                        onSend = viewModel::sendQuestion,
                        onQuickPrompt = viewModel::sendQuickPrompt,
                        onStop = viewModel::stopGeneration,
                        onSummaryClick = viewModel::runSummary,
                        onCitationClick = viewModel::openCitation,
                        onCopyMessage = handleCopy,
                        onNavigateToModels = onNavigateToModels,
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight()
                    )
                }
            } else {
                TabRow(selectedTabIndex = state.selectedTabIndex) {
                    Tab(
                        selected = state.selectedTabIndex == 0,
                        onClick = { viewModel.selectTab(0) },
                        text = { Text("Reader") },
                        icon = { Icon(Icons.Rounded.Book, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                    Tab(
                        selected = state.selectedTabIndex == 1,
                        onClick = { viewModel.selectTab(1) },
                        text = { Text("AI Chat") },
                        icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    )
                }

                if (state.selectedTabIndex == 0) {
                    DocumentReaderPane(
                        documents = state.documents,
                        activeDocId = state.activeReaderDocumentId,
                        pages = state.pages,
                        targetPageNumber = state.targetPageNumber,
                        onSelectDoc = viewModel::selectReaderDocument,
                        onTargetPageConsumed = viewModel::clearTargetPage,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AiChatPane(
                        isGeneralMode = false,
                        messages = state.messages,
                        inputText = state.inputText,
                        isGenerating = state.isGenerating,
                        modelLoaded = state.llmStatus.isModelLoaded,
                        onInputChange = viewModel::onInputChange,
                        onSend = viewModel::sendQuestion,
                        onQuickPrompt = viewModel::sendQuickPrompt,
                        onStop = viewModel::stopGeneration,
                        onSummaryClick = viewModel::runSummary,
                        onCitationClick = viewModel::openCitation,
                        onCopyMessage = handleCopy,
                        onNavigateToModels = onNavigateToModels,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatModeBadge(
    isGeneralMode: Boolean,
    onlineToolsEnabled: Boolean = false
) {
    val showOnline = isGeneralMode && onlineToolsEnabled
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = when {
            showOnline -> MaterialTheme.colorScheme.tertiaryContainer
            isGeneralMode -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.primaryContainer
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = when {
                    showOnline -> Icons.Rounded.Language
                    isGeneralMode -> Icons.Rounded.Forum
                    else -> Icons.Rounded.Book
                },
                contentDescription = null,
                tint = when {
                    showOnline -> MaterialTheme.colorScheme.onTertiaryContainer
                    isGeneralMode -> MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                },
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = when {
                    showOnline -> "General Chat (Online Tools ON)"
                    isGeneralMode -> "General Chat (Offline AI)"
                    else -> "Document Chat"
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    showOnline -> MaterialTheme.colorScheme.onTertiaryContainer
                    isGeneralMode -> MaterialTheme.colorScheme.onSecondaryContainer
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                },
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DocumentReaderPane(
    documents: List<DocumentItem>,
    activeDocId: Long?,
    pages: List<DocumentPage>,
    targetPageNumber: Int?,
    onSelectDoc: (Long) -> Unit,
    onTargetPageConsumed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    LaunchedEffect(targetPageNumber, pages) {
        if (targetPageNumber != null && pages.isNotEmpty()) {
            val idx = pages.indexOfFirst { it.pageNumber == targetPageNumber }
            if (idx >= 0) {
                listState.animateScrollToItem(idx)
            }
            onTargetPageConsumed()
        }
    }

    Column(modifier = modifier) {
        if (documents.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(documents, key = { it.id }) { doc ->
                    FilterChip(
                        selected = doc.id == activeDocId,
                        onClick = { onSelectDoc(doc.id) },
                        label = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { FormatBadge(doc.format) }
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        if (pages.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Document pages will appear here once indexing completes.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp)
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(pages, key = { it.id }) { page ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Page ${page.pageNumber} • ${page.chapterTitle}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (page.isOcrExtracted) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = "OCR",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = page.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiChatPane(
    isGeneralMode: Boolean,
    messages: List<ChatMessage>,
    inputText: String,
    isGenerating: Boolean,
    modelLoaded: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onQuickPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onSummaryClick: (SummaryMode) -> Unit,
    onCitationClick: (CitationSource) -> Unit,
    onCopyMessage: (String) -> Unit,
    onNavigateToModels: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    Column(modifier = modifier) {
        // Multi-mode one-tap Map-Reduce summarization chips only in Document RAG mode
        if (!isGeneralMode) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(SummaryMode.entries) { mode ->
                    AssistChip(
                        onClick = { onSummaryClick(mode) },
                        enabled = !isGenerating,
                        label = { Text(mode.shortLabel) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Summarize,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = if (isGeneralMode) Icons.Rounded.Forum else Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = if (isGeneralMode) {
                                "Ask anything — 100% offline"
                            } else {
                                "Ask anything about your documents"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (isGeneralMode) {
                                "Multi-turn conversations run privately on your device using your active .gguf model with Markdown, tables, and code blocks."
                            } else {
                                "Responses stream token-by-token on device with clickable [Page X] / [Chapter Y] citations, tables, and Markdown."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (!modelLoaded) {
                            Button(onClick = onNavigateToModels) {
                                Icon(Icons.Rounded.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Open Model Manager")
                            }
                        } else if (isGeneralMode) {
                            Spacer(Modifier.height(4.dp))
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                GENERAL_STARTER_PROMPTS.forEach { suggestion ->
                                    Surface(
                                        onClick = { onQuickPrompt(suggestion) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = suggestion,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatMessageBubble(
                    message = msg,
                    isGeneralMode = isGeneralMode,
                    onCitationClick = onCitationClick,
                    onCopyClick = onCopyMessage
                )
            }
        }

        // Persistent one-tap banner above composer when messages exist but no model is loaded
        if (!modelLoaded && messages.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "No .gguf model loaded",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onNavigateToModels) {
                        Text("Load Model")
                    }
                }
            }
        }

        // Composer bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = onInputChange,
                    placeholder = {
                        Text(
                            if (isGeneralMode) "Message offline AI…" else "Ask a question with citations…"
                        )
                    },
                    maxLines = 4,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.weight(1f)
                )
                if (isGenerating) {
                    FilledIconButton(
                        onClick = onStop,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop generation")
                    }
                } else {
                    FilledIconButton(
                        onClick = onSend,
                        enabled = inputText.isNotBlank(),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send")
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    isGeneralMode: Boolean,
    onCitationClick: (CitationSource) -> Unit,
    onCopyClick: (String) -> Unit
) {
    val isUser = message.role == MessageRole.USER

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            border = if (isUser) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.85f else 0.96f)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isUser) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    if (message.content.isBlank() && message.isStreaming) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(
                                if (isGeneralMode) "Thinking…" else "Searching context & thinking…",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else {
                        MarkdownContent(
                            markdown = message.content,
                            citations = message.citations,
                            onCitationClick = onCitationClick
                        )
                    }

                    // Clickable source chips beneath assistant answer (Document RAG mode)
                    if (message.citations.isNotEmpty() && !message.isStreaming) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(message.citations) { cit ->
                                Surface(
                                    onClick = { onCitationClick(cit) },
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                ) {
                                    Text(
                                        text = cit.shortLabel(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Metadata + Copy response action bar
                    if (!message.isStreaming && message.content.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = buildString {
                                    if (message.tokensPerSecond > 0f) {
                                        append("${String.format(Locale.US, "%.1f", message.tokensPerSecond)} tok/s • ")
                                    }
                                    append(Formatters.formatDateTime(message.createdAt))
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            IconButton(
                                onClick = { onCopyClick(message.content) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy response",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenameSessionDialog(
    currentTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember(currentTitle) { mutableStateOf(currentTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Chat") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                label = { Text("Chat title") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(draft) },
                enabled = draft.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ChatHistorySheet(
    sessions: List<ChatSession>,
    activeSessionId: Long?,
    onSelect: (ChatSession) -> Unit,
    onNewChat: () -> Unit,
    onRename: (ChatSession) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Chat History", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                AssistChip(
                    onClick = onNewChat,
                    label = { Text("New Chat") },
                    leadingIcon = { Icon(Icons.Rounded.AddComment, contentDescription = null, modifier = Modifier.size(16.dp)) }
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (sessions.isEmpty()) {
                Text(
                    "No saved chats yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.height(340.dp)
                ) {
                    items(sessions, key = { it.id }) { session ->
                        val isActive = session.id == activeSessionId
                        Surface(
                            onClick = { onSelect(session) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActive) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = if (session.isGeneralChat) {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer
                                            }
                                        ) {
                                            Text(
                                                text = if (session.isGeneralChat) "General" else "Docs",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (session.isGeneralChat) {
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                },
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                        Text(
                                            session.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        "${session.documentTitlesSummary} • ${Formatters.formatRelativeAge(session.updatedAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(4.dp))
                                IconButton(onClick = { onRename(session) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Rename chat", modifier = Modifier.size(16.dp))
                                }
                                IconButton(onClick = { onDelete(session.id) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete chat", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
