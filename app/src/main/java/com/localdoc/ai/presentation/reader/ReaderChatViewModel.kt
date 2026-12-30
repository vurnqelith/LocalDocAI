package com.localdoc.ai.presentation.reader

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdoc.ai.core.memory.MemoryMonitor
import com.localdoc.ai.core.storage.ExportManager
import com.localdoc.ai.data.agent.AgentOrchestrator
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatMode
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
    val chatMode: ChatMode = ChatMode.DOCUMENT_RAG,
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
    val onlineToolsEnabled: Boolean = false,
    val agentToolsEnabled: Boolean = true,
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
    private val agentOrchestrator: AgentOrchestrator,
    private val summarizeUseCase: MapReduceSummarizeUseCase,
    private val llamaEngine: LlamaEngine,
    private val memoryMonitor: MemoryMonitor,
    private val exportManager: ExportManager
) : ViewModel() {

    private val rawDocIds: String = savedStateHandle.get<String>("docIds").orEmpty()
    private val routeDocIds: List<Long> = rawDocIds
        .split(",")
        .mapNotNull { it.trim().toLongOrNull() }
        .distinct()

    private val initialMode: ChatMode = run {
        val rawMode = savedStateHandle.get<String>("mode")
        val parsed = rawMode?.let { runCatching { ChatMode.valueOf(it) }.getOrNull() }
        when {
            parsed == ChatMode.GENERAL || routeDocIds.isEmpty() -> ChatMode.GENERAL
            else -> ChatMode.DOCUMENT_RAG
        }
    }

    private val _uiState = MutableStateFlow(ReaderChatUiState(chatMode = initialMode))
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
            settingsRepository.observeSettings().collect { appSettings ->
                _uiState.update {
                    it.copy(
                        onlineToolsEnabled = appSettings.enableOnlineTools,
                        agentToolsEnabled = appSettings.enableAgentTools
                    )
                }
            }
        }
        viewModelScope.launch {
            chatRepository.observeSessions().collect { sessions ->
                _uiState.update { state ->
                    val refreshedActive = state.activeSession?.let { active ->
                        sessions.firstOrNull { it.id == active.id } ?: active
                    }
                    state.copy(allSessions = sessions, activeSession = refreshedActive)
                }
            }
        }
        initializeSession()
    }

    private fun initializeSession() {
        viewModelScope.launch {
            if (initialMode == ChatMode.GENERAL) {
                val session = chatRepository.getOrCreateSessionForDocuments(
                    documentIds = emptyList(),
                    title = DEFAULT_GENERAL_CHAT_TITLE,
                    docsSummary = GENERAL_CHAT_SUMMARY
                )
                _uiState.update {
                    it.copy(
                        chatMode = ChatMode.GENERAL,
                        documents = emptyList(),
                        activeReaderDocumentId = null,
                        pages = emptyList(),
                        activeSession = session,
                        selectedTabIndex = 1
                    )
                }
                observeMessagesForSession(session.id)
            } else {
                loadDocumentSession(routeDocIds)
            }
        }
    }

    private suspend fun loadDocumentSession(docIds: List<Long>) {
        val docs = documentRepository.getDocumentsByIds(docIds)
        docs.forEach { documentRepository.touchLastOpened(it.id) }
        val firstDocId = docs.firstOrNull()?.id
        val summaryTitle = when (docs.size) {
            0 -> "Document Chat"
            1 -> docs.first().title
            else -> "${docs.size} Documents (${docs.first().title}…)"
        }
        val docsSummary = docs.joinToString(", ") { it.title }.ifBlank { "No document" }

        val session = chatRepository.getOrCreateSessionForDocuments(
            documentIds = docIds,
            title = summaryTitle,
            docsSummary = docsSummary
        )

        _uiState.update {
            it.copy(
                chatMode = ChatMode.DOCUMENT_RAG,
                documents = docs,
                activeReaderDocumentId = firstDocId,
                activeSession = session
            )
        }

        if (firstDocId != null) {
            observePagesForDocument(firstDocId)
        } else {
            pagesJob?.cancel()
            _uiState.update { it.copy(pages = emptyList()) }
        }
        observeMessagesForSession(session.id)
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

    fun sendQuickPrompt(prompt: String) {
        if (_uiState.value.isGenerating) return
        _uiState.update { it.copy(inputText = prompt) }
        sendQuestion()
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
        if (_uiState.value.isGenerating) {
            stopGeneration()
        }
        viewModelScope.launch {
            val state = _uiState.value
            val session = if (state.chatMode == ChatMode.GENERAL) {
                chatRepository.createSession(
                    documentIds = emptyList(),
                    title = DEFAULT_GENERAL_CHAT_TITLE,
                    docsSummary = GENERAL_CHAT_SUMMARY
                )
            } else {
                val docs = state.documents
                val docIds = state.activeSession?.documentIds?.takeIf { it.isNotEmpty() } ?: routeDocIds
                val title = when (docs.size) {
                    1 -> "${docs.first().title} • New Chat"
                    else -> "Multi-Doc Chat (${docs.size})"
                }
                val summary = docs.joinToString(", ") { it.title }.ifBlank { "Document Chat" }
                chatRepository.createSession(docIds, title, summary)
            }
            _uiState.update {
                it.copy(
                    activeSession = session,
                    inputText = "",
                    messages = emptyList(),
                    selectedTabIndex = 1
                )
            }
            observeMessagesForSession(session.id)
        }
    }

    fun openSession(session: ChatSession) {
        if (_uiState.value.isGenerating) {
            stopGeneration()
        }
        viewModelScope.launch {
            if (session.isGeneralChat) {
                pagesJob?.cancel()
                _uiState.update {
                    it.copy(
                        chatMode = ChatMode.GENERAL,
                        documents = emptyList(),
                        activeReaderDocumentId = null,
                        pages = emptyList(),
                        activeSession = session,
                        selectedTabIndex = 1
                    )
                }
            } else {
                val docs = documentRepository.getDocumentsByIds(session.documentIds)
                val firstDocId = docs.firstOrNull()?.id
                _uiState.update {
                    it.copy(
                        chatMode = ChatMode.DOCUMENT_RAG,
                        documents = docs,
                        activeReaderDocumentId = firstDocId,
                        activeSession = session
                    )
                }
                if (firstDocId != null) {
                    observePagesForDocument(firstDocId)
                } else {
                    pagesJob?.cancel()
                    _uiState.update { it.copy(pages = emptyList()) }
                }
            }
            observeMessagesForSession(session.id)
        }
    }

    fun renameSession(sessionId: Long, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            chatRepository.renameSession(sessionId, cleaned)
            _uiState.update { state ->
                val updatedActive = if (state.activeSession?.id == sessionId) {
                    state.activeSession.copy(title = cleaned)
                } else {
                    state.activeSession
                }
                state.copy(
                    activeSession = updatedActive,
                    exportFeedback = "Chat renamed to \"$cleaned\""
                )
            }
        }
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

        val mode = _uiState.value.chatMode
        _uiState.update { it.copy(inputText = "", isGenerating = true) }

        generationJob = viewModelScope.launch {
            val historySnapshot = _uiState.value.messages
            val activeDocIds = if (mode == ChatMode.GENERAL) {
                emptyList()
            } else {
                session.documentIds.ifEmpty { routeDocIds }
            }

            // Auto-title fresh general chats from the user's first message
            if (mode == ChatMode.GENERAL && session.title == DEFAULT_GENERAL_CHAT_TITLE && historySnapshot.isEmpty()) {
                val autoTitle = deriveSessionTitle(question)
                chatRepository.renameSession(session.id, autoTitle)
                _uiState.update { state ->
                    if (state.activeSession?.id == session.id) {
                        state.copy(activeSession = state.activeSession.copy(title = autoTitle))
                    } else {
                        state
                    }
                }
            }

            chatRepository.insertMessage(session.id, MessageRole.USER, question)
            val assistantMsgId = chatRepository.insertMessage(
                sessionId = session.id,
                role = MessageRole.ASSISTANT,
                content = "",
                isStreaming = true
            )

            val appSettings = settingsRepository.getCurrentSettings()
            val settings = appSettings.inference
            var latestContent = ""
            var latestCitations: List<CitationSource> = emptyList()
            var latestTps = 0f

            try {
                val streamFlow = if (mode == ChatMode.GENERAL || activeDocIds.isEmpty()) {
                    agentOrchestrator.runGeneralWithTools(
                        question = question,
                        recentHistory = historySnapshot,
                        appSettings = appSettings
                    )
                } else {
                    ragQueryUseCase.executeForMode(
                        mode = mode,
                        question = question,
                        documentIds = activeDocIds,
                        recentHistory = historySnapshot,
                        settings = settings
                    )
                }
                streamFlow.collect { update ->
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
        if (_uiState.value.isGenerating || _uiState.value.chatMode == ChatMode.GENERAL) return

        _uiState.update { it.copy(isGenerating = true, selectedTabIndex = 1) }

        generationJob = viewModelScope.launch {
            val activeDocIds = session.documentIds.ifEmpty { routeDocIds }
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

    companion object {
        const val DEFAULT_GENERAL_CHAT_TITLE = "New General Chat"
        const val GENERAL_CHAT_SUMMARY = "General Chat (Offline AI)"

        fun deriveSessionTitle(firstQuestion: String): String {
            val singleLine = firstQuestion.replace(Regex("\\s+"), " ").trim()
            return if (singleLine.length <= 42) singleLine else singleLine.take(41).trimEnd() + "…"
        }
    }
}
