package com.localdoc.ai.presentation.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdoc.ai.core.memory.MemoryMonitor
import com.localdoc.ai.core.memory.MemoryPressureHandler
import com.localdoc.ai.data.embedding.OnnxEmbeddingEngine
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.worker.IndexingScheduler
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.DocumentItem
import com.localdoc.ai.domain.model.EmbeddingEngineStatus
import com.localdoc.ai.domain.model.LlmEngineStatus
import com.localdoc.ai.domain.model.RamSnapshot
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.usecase.ImportDocumentUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LibraryUiState(
    val documents: List<DocumentItem> = emptyList(),
    val filteredDocuments: List<DocumentItem> = emptyList(),
    val searchQuery: String = "",
    val selectedFormat: DocumentFormat? = null,
    val selectedDocIdsForChat: Set<Long> = emptySet(),
    val multiSelectMode: Boolean = false,
    val ramSnapshot: RamSnapshot = RamSnapshot(),
    val llmStatus: LlmEngineStatus = LlmEngineStatus(),
    val embeddingStatus: EmbeddingEngineStatus = EmbeddingEngineStatus(),
    val lowRamBanner: String? = null,
    val feedbackMessage: String? = null
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val documentRepository: DocumentRepository,
    private val importDocumentUseCase: ImportDocumentUseCase,
    private val indexingScheduler: IndexingScheduler,
    memoryMonitor: MemoryMonitor,
    private val memoryPressureHandler: MemoryPressureHandler,
    llamaEngine: LlamaEngine,
    embeddingEngine: OnnxEmbeddingEngine
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedFormat = MutableStateFlow<DocumentFormat?>(null)
    private val selectedDocIds = MutableStateFlow<Set<Long>>(emptySet())
    private val multiSelectMode = MutableStateFlow(false)
    private val feedbackMessage = MutableStateFlow<String?>(null)

    private val filterFlow = combine(
        documentRepository.observeDocuments(),
        searchQuery,
        selectedFormat,
        selectedDocIds,
        multiSelectMode
    ) { docs, query, format, selectedIds, multi ->
        val filtered = docs.filter { doc ->
            val matchesFormat = format == null || doc.format == format
            val matchesQuery = query.isBlank() ||
                doc.title.contains(query, ignoreCase = true) ||
                doc.fileName.contains(query, ignoreCase = true)
            matchesFormat && matchesQuery
        }
        val validSelection = selectedIds.intersect(docs.map { it.id }.toSet())
        FilterSlice(docs, filtered, query, format, validSelection, multi && validSelection.isNotEmpty())
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        filterFlow,
        memoryMonitor.ramSnapshot,
        llamaEngine.status,
        embeddingEngine.status,
        combine(memoryPressureHandler.lowRamEventMessage, feedbackMessage) { a, b -> a to b }
    ) { slice, ram, llm, emb, banners ->
        LibraryUiState(
            documents = slice.allDocs,
            filteredDocuments = slice.filteredDocs,
            searchQuery = slice.query,
            selectedFormat = slice.format,
            selectedDocIdsForChat = slice.selectedIds,
            multiSelectMode = slice.multiSelect,
            ramSnapshot = ram,
            llmStatus = llm,
            embeddingStatus = emb,
            lowRamBanner = banners.first,
            feedbackMessage = banners.second
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    private data class FilterSlice(
        val allDocs: List<DocumentItem>,
        val filteredDocs: List<DocumentItem>,
        val query: String,
        val format: DocumentFormat?,
        val selectedIds: Set<Long>,
        val multiSelect: Boolean
    )

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
    }

    fun onSelectFormat(format: DocumentFormat?) {
        selectedFormat.value = if (selectedFormat.value == format) null else format
    }

    fun importDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var imported = 0
            val errors = mutableListOf<String>()
            uris.forEach { uri ->
                importDocumentUseCase(uri)
                    .onSuccess { imported++ }
                    .onFailure { errors.add(it.message ?: "Import failed") }
            }
            feedbackMessage.value = when {
                errors.isEmpty() -> "Queued $imported document(s) for background indexing."
                imported > 0 -> "Queued $imported document(s); ${errors.size} skipped: ${errors.first()}"
                else -> errors.first()
            }
        }
    }

    fun toggleDocumentSelection(docId: Long) {
        val current = selectedDocIds.value.toMutableSet()
        if (!current.add(docId)) {
            current.remove(docId)
        }
        selectedDocIds.value = current
        multiSelectMode.value = current.isNotEmpty()
    }

    fun clearSelection() {
        selectedDocIds.value = emptySet()
        multiSelectMode.value = false
    }

    fun cancelIndexing(docId: Long) {
        indexingScheduler.cancel(docId)
    }

    fun retryIndexing(docId: Long) {
        indexingScheduler.enqueue(docId)
        feedbackMessage.value = "Re-queued document for indexing."
    }

    fun deleteDocument(docId: Long) {
        viewModelScope.launch {
            documentRepository.deleteDocument(docId)
            val current = selectedDocIds.value.toMutableSet()
            current.remove(docId)
            selectedDocIds.value = current
            if (current.isEmpty()) multiSelectMode.value = false
            feedbackMessage.value = "Document removed from library."
        }
    }

    fun dismissLowRamBanner() {
        memoryPressureHandler.clearLowRamBanner()
    }

    fun clearFeedback() {
        feedbackMessage.value = null
    }
}
