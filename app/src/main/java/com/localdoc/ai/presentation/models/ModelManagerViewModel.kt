package com.localdoc.ai.presentation.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdoc.ai.core.memory.MemoryMonitor
import com.localdoc.ai.data.embedding.OnnxEmbeddingEngine
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.domain.model.EmbeddingEngineStatus
import com.localdoc.ai.domain.model.LlmEngineStatus
import com.localdoc.ai.domain.model.LocalModel
import com.localdoc.ai.domain.model.RamSnapshot
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.repository.ModelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ModelImportProgress(
    val fraction: Float = 0f,
    val message: String = ""
)

data class ModelManagerUiState(
    val models: List<LocalModel> = emptyList(),
    val pendingConfirmationModel: LocalModel? = null,
    val importProgress: ModelImportProgress? = null,
    val llmStatus: LlmEngineStatus = LlmEngineStatus(),
    val embeddingStatus: EmbeddingEngineStatus = EmbeddingEngineStatus(),
    val ramSnapshot: RamSnapshot = RamSnapshot(),
    val feedbackMessage: String? = null
)

@HiltViewModel
class ModelManagerViewModel @Inject constructor(
    private val modelRepository: ModelRepository,
    private val documentRepository: DocumentRepository,
    private val llamaEngine: LlamaEngine,
    private val embeddingEngine: OnnxEmbeddingEngine,
    memoryMonitor: MemoryMonitor
) : ViewModel() {

    private val pendingConfirm = MutableStateFlow<LocalModel?>(null)
    private val importProgress = MutableStateFlow<ModelImportProgress?>(null)
    private val feedback = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ModelManagerUiState> = combine(
        modelRepository.observeModels(),
        pendingConfirm,
        importProgress,
        combine(llamaEngine.status, embeddingEngine.status, memoryMonitor.ramSnapshot) { a, b, c ->
            Triple(a, b, c)
        },
        feedback
    ) { models, pending, prog, triple, msg ->
        ModelManagerUiState(
            models = models,
            pendingConfirmationModel = pending,
            importProgress = prog,
            llmStatus = triple.first,
            embeddingStatus = triple.second,
            ramSnapshot = triple.third,
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ModelManagerUiState()
    )

    fun onModelUriSelected(uri: Uri) {
        viewModelScope.launch {
            importProgress.value = ModelImportProgress(0.02f, "Inspecting GGUF header...")
            modelRepository.inspectModelUri(uri)
                .onSuccess { preview ->
                    importProgress.value = null
                    if (preview.exceeds6GbRamSafeThreshold) {
                        // Show explicit 6GB RAM safety warning confirmation before copying >2.8GB file
                        pendingConfirm.value = preview
                    } else {
                        performModelImport(uri)
                    }
                }
                .onFailure { err ->
                    importProgress.value = null
                    feedback.value = err.message ?: "Selected file is not a valid GGUF model."
                }
        }
    }

    fun confirmOversizedImport() {
        val model = pendingConfirm.value ?: return
        pendingConfirm.value = null
        performModelImport(Uri.parse(model.sourceUriString))
    }

    fun cancelOversizedImport() {
        pendingConfirm.value = null
    }

    private fun performModelImport(uri: Uri) {
        viewModelScope.launch {
            importProgress.value = ModelImportProgress(0.01f, "Starting import...")
            modelRepository.importModelFromUri(uri) { frac, stage ->
                importProgress.value = ModelImportProgress(frac, stage)
            }.onSuccess { imported ->
                importProgress.value = null
                feedback.value = "Imported '${imported.displayName}' (${imported.quantization})."
            }.onFailure { err ->
                importProgress.value = null
                feedback.value = "Import failed: ${err.message}"
            }
        }
    }

    fun switchActiveModel(model: LocalModel) {
        viewModelScope.launch {
            feedback.value = "Loading ${model.displayName} via mmap..."
            modelRepository.setActiveModel(model.id)
                .onSuccess {
                    feedback.value = "Active model: ${model.displayName}"
                }
                .onFailure { err ->
                    feedback.value = "Failed to switch model: ${err.message}"
                }
        }
    }

    fun unloadCurrentModel() {
        viewModelScope.launch {
            llamaEngine.unloadModel()
            feedback.value = "Model unloaded from memory."
        }
    }

    fun deleteModel(model: LocalModel) {
        viewModelScope.launch {
            modelRepository.deleteModel(model.id)
                .onSuccess {
                    feedback.value = "Deleted '${model.displayName}' and freed disk space."
                }
                .onFailure { err ->
                    feedback.value = "Delete failed: ${err.message}"
                }
        }
    }

    fun importOnnxEmbeddingModel(uri: Uri) {
        viewModelScope.launch {
            embeddingEngine.importOnnxModel(uri)
                .onSuccess { status ->
                    feedback.value = if (status.isOnnxReady) {
                        "ONNX embedding model active! Re-index documents for neural vector search."
                    } else {
                        "ONNX model saved. Now import the matching vocab.txt file."
                    }
                }
                .onFailure { err -> feedback.value = "ONNX import failed: ${err.message}" }
        }
    }

    fun importEmbeddingVocab(uri: Uri) {
        viewModelScope.launch {
            embeddingEngine.importVocabFile(uri)
                .onSuccess { status ->
                    feedback.value = if (status.isOnnxReady) {
                        "all-MiniLM-L6-v2 ready! Re-index documents to upgrade embeddings."
                    } else {
                        "vocab.txt saved. Import all-MiniLM-L6-v2.onnx to activate."
                    }
                }
                .onFailure { err -> feedback.value = "Vocab import failed: ${err.message}" }
        }
    }

    fun reindexAllForEmbeddings() {
        viewModelScope.launch {
            documentRepository.reindexAllDocumentsRequested()
            feedback.value = "Queued all documents for re-indexing."
        }
    }

    fun clearFeedback() {
        feedback.update { null }
    }
}
