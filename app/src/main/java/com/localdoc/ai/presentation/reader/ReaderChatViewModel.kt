package com.localdoc.ai.presentation.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdoc.ai.core.memory.MemoryMonitor
import com.localdoc.ai.core.storage.ExportManager
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatSession
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.DocumentItem
import com.localdoc.ai.domain.model.DocumentPage
import com.localdoc.ai.domain.model.LlmEngineStatus
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.model.RamSnapshot
import com.localdoc.ai.domain.model.SummaryMode
import com.localdoc.ai.domain.repository.ChatRepository
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.repository.SettingsRepository
import com.localdoc.ai.domain.usecase.MapReduceSummarizeUseCase
import com.localdoc.ai.domain.usecase.RagQueryUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class ReaderChatUiState(
    val documents: List<DocumentItem> = emptyList(),
    val activeReaderDocumentId: Long? = null,
    val pages: List<DocumentPage> = emptyList(),
    val targetPageNumber: Int? = null,
    val activeSession: ChatSession? = null,
    val allSessions: List<ChatSession> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val isGenerating: Boolean = false,
    val activeCitation: CitationSource? = null,
    val llmStatus: LlmEngineStatus = LlmEngineStatus(),
    val ramSnapshot: RamSnapshot = RamSnapshot(),
    val selectedTabIndex: Int = 1, // 0 = Reader, 1 = AI Chat
    val exportFeedback: String? = null,
    val exportedShareFile: Pair<File, String>? = null
)

@HiltViewModel
class ReaderChatViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val documentRepository: DocumentRepository,
    private val chatRepository: ChatRepository,
    private val settingsRepository: SettingsRepository,
    private val ragQueryUseCase: RagQueryUseCase,
    private val summarizeUseCase: MapReduceSummarizeUseCase,
    private val llamaEngine: LlamaEngine,
    private val memoryMonitor: MemoryMonitor,
    private val exportManager: ExportManager
) : ViewModel() {

    private val rawDocIds: String = savedStateHandle.get<String>("docIds").orEmpty()
    private val documentIds: List<Long> = rawDocIds
        .split(",")
        .mapNotNull { it.trim().toLongOrNull() }
        .distinct()

    private val _uiState = MutableStateFlow(ReaderChatUiState())
    val uiState: StateFlow<ReaderChatUiState> = _uiState.asStateFlow()

    private var messagesJob: Job? = null
    private var pagesJob: Job? = null
    private var generationJob: Job? = null

    init {
        viewModelScope.launch {
            llamaEngine.status.collect { status ->
                _uiState.update { it.copy(llmStatus = status, isGenerating = status.isGenerating || it.isGenerating) }
            }
        }
        viewModelScope.launch {
            memoryMonitor.ramSnapshot.collect { snap ->
                _uiState.update { it.copy(ramSnapshot = snap) }
            }
        }
        viewModelScope.launch {
            chatRepository.observeSessions().collect { sessions ->
                _uiState.update { it.copy(allSessions = sessions) }
            }
        }
        initializeDocumentsAndSession()
    }

    private fun initializeDocumentsAndSession() {
        viewModelScope.launch {
            val docs = documentRepository.getDocumentsByIds(documentIds)
            docs.forEach { documentRepository.touchLastOpened(it.id) }
            val firstDocId = docs.firstOrNull()?.id
            val summaryTitle = when (docs.size) {
                0 -> "Document Chat"
                1 -> docs.first().title
                else -> "${docs.size} Documents (${docs.first().title}…)"
            }
            val docsSummary = docs.joinToString(", ") { it.title }.ifBlank { "No document" }

            val session = chatRepository.getOrCreateSessionForDocuments(
                documentIds = documentIds,
                title = summaryTitle,
                docsSummary = docsSummary
            )

            _uiState.update {
                it.copy(
                    documents = docs,
                    activeReaderDocumentId = firstDocId,
                    activeSession = session
                )
            }

            if (firstDocId != null) {
                observePagesForDocument(firstDocId)
            }
            observeMessagesForSession(session.id)
        }
    }

    private fun observePagesForDocument(documentId: Long) {
        pagesJob?.cancel()
        pagesJob = viewModelScope.launch {
            documentRepository.observePages(documentId).collect { pageList ->
                _uiState.update { it.copy(pages = pageList) }
            }
        }
    }

    private fun observeMessagesForSession(sessionId: Long) {
        messagesJob?.cancel()
        messagesJob = viewModelScope.launch {
            chatRepository.observeMessages(sessionId).collect { list ->
                _uiState.update { it.copy(messages = list) }
            }
        }
    }

    fun selectReaderDocument(documentId: Long) {
        _uiState.update { it.copy(activeReaderDocumentId = documentId, targetPageNumber = null) }
        observePagesForDocument(documentId)
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTabIndex = index) }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    fun openCitation(citation: CitationSource) {
        _uiState.update { it.copy(activeCitation = citation) }
    }

    fun dismissCitation() {
        _uiState.update { it.copy(activeCitation = null) }
    }

    fun jumpToPage(documentId: Long, pageNumber: Int) {
        if (_uiState.value.activeReaderDocumentId != documentId) {
            selectReaderDocument(documentId)
        }
        _uiState.update { it.copy(targetPageNumber = pageNumber, selectedTabIndex = 0) }
    }

    fun clearTargetPage() {
        _uiState.update { it.copy(targetPageNumber = null) }
    }

    fun startNewSession() {
        viewModelScope.launch {
            val docs = _uiState.value.documents
            val title = if (docs.size == 1) {
                "${docs.first().title} • New Chat"
            } else {
                "Multi-Doc Chat (${docs.size})"
            }
            val summary = docs.joinToString(", ") { it.title }
            val session = chatRepository.createSession(documentIds, title, summary)
            _uiState.update { it.copy(activeSession = session) }
            observeMessagesForSession(session.id)
        }
    }

    fun openSession(session: ChatSession) {
        _uiState.update { it.copy(activeSession = session) }
        observeMessagesForSession(session.id)
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            val wasActive = _uiState.value.activeSession?.id == sessionId
            chatRepository.deleteSession(sessionId)
            if (wasActive) {
                startNewSession()
            }
        }
    }

    fun sendQuestion() {
        val question = _uiState.value.inputText.trim()
        val session = _uiState.value.activeSession ?: return
        if (question.isEmpty() || _uiState.value.isGenerating) return

        _uiState.update { it.copy(inputText = "", isGenerating = true) }

        generationJob = viewModelScope.launch {
            val historySnapshot = _uiState.value.messages
            val activeDocIds = session.documentIds.ifEmpty { documentIds }

            chatRepository.insertMessage(session.id, MessageRole.USER, question)
            val assistantMsgId = chatRepository.insertMessage(
                sessionId = session.id,
                role = MessageRole.ASSISTANT,
                content = "",
                isStreaming = true
            )

            val settings = settingsRepository.getCurrentSettings().inference
            var latestContent = ""
            var latestCitations: List<CitationSource> = emptyList()
            var latestTps = 0f

            try {
                ragQueryUseCase.execute(question, activeDocIds, historySnapshot, settings).collect { update ->
                    latestCitations = update.citations
                    latestTps = update.tokensPerSecond
                    latestContent = when {
                        update.error != null && update.accumulatedText.isBlank() ->
                            "**Error:** ${update.error}"
                        update.error != null ->
                            "${update.accumulatedText}\n\n*Note: ${update.error}*"
                        else -> update.accumulatedText
                    }
                    chatRepository.updateStreamingMessage(
                        messageId = assistantMsgId,
                        content = latestContent,
                        citations = latestCitations,
                        isStreaming = !update.isFinished,
                        tokensPerSecond = latestTps
                    )
                }
            } finally {
                chatRepository.updateStreamingMessage(
                    messageId = assistantMsgId,
                    content = latestContent.ifBlank { "*Generation stopped.*" },
                    citations = latestCitations,
                    isStreaming = false,
                    tokensPerSecond = latestTps
                )
                _uiState.update { it.copy(isGenerating = false) }
            }
        }
    }

    fun runSummary(mode: SummaryMode) {
        val session = _uiState.value.activeSession ?: return
        if (_uiState.value.isGenerating) return

        _uiState.update { it.copy(isGenerating = true, selectedTabIndex = 1) }

        generationJob = viewModelScope.launch {
            val activeDocIds = session.documentIds.ifEmpty { documentIds }
            chatRepository.insertMessage(session.id, MessageRole.USER, "Generate ${mode.label}")
            val assistantMsgId = chatRepository.insertMessage(
                sessionId = session.id,
                role = MessageRole.ASSISTANT,
                content = "*Preparing sequential Map-Reduce summary...*",
                isStreaming = true
            )

            val settings = settingsRepository.getCurrentSettings().inference
            var latestContent = ""
            var latestCitations: List<CitationSource> = emptyList()
            var latestTps = 0f

            try {
                summarizeUseCase.summarize(activeDocIds, mode, settings).collect { update ->
                    latestCitations = update.citations
                    latestTps = update.tokensPerSecond
                    latestContent = when {
                        update.error != null && update.accumulatedText.isBlank() ->
                            "**Error:** ${update.error}"
                        update.error != null ->
                            "${update.accumulatedText}\n\n*Note: ${update.error}*"
                        else -> update.accumulatedText
                    }
                    chatRepository.updateStreamingMessage(
                        messageId = assistantMsgId,
                        content = latestContent,
                        citations = latestCitations,
                        isStreaming = !update.isFinished,
                        tokensPerSecond = latestTps
                    )
                }
            } finally {
                chatRepository.updateStreamingMessage(
                    messageId = assistantMsgId,
                    content = latestContent.ifBlank { "*Summary stopped.*" },
                    citations = latestCitations,
                    isStreaming = false,
                    tokensPerSecond = latestTps
                )
                _uiState.update { it.copy(isGenerating = false) }
            }
        }
    }

    fun stopGeneration() {
        llamaEngine.stopGeneration()
        generationJob?.cancel()
        _uiState.update { it.copy(isGenerating = false) }
    }

    fun exportMarkdown() {
        val session = _uiState.value.activeSession ?: return
        viewModelScope.launch {
            val messages = chatRepository.getMessages(session.id)
            exportManager.exportToMarkdown(session, messages)
                .onSuccess { file ->
                    _uiState.update {
                        it.copy(
                            exportFeedback = "Saved Markdown: ${file.name}",
                            exportedShareFile = file to "text/markdown"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(exportFeedback = "Export failed: ${err.message}") }
                }
        }
    }

    fun exportPdf() {
        val session = _uiState.value.activeSession ?: return
        viewModelScope.launch {
            val messages = chatRepository.getMessages(session.id)
            exportManager.exportToPdf(session, messages)
                .onSuccess { file ->
                    _uiState.update {
                        it.copy(
                            exportFeedback = "Saved PDF: ${file.name}",
                            exportedShareFile = file to "application/pdf"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(exportFeedback = "PDF export failed: ${err.message}") }
                }
        }
    }

    fun clearExportFeedback() {
        _uiState.update { it.copy(exportFeedback = null, exportedShareFile = null) }
    }
}
