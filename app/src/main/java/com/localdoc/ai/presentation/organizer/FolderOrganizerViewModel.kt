package com.localdoc.ai.presentation.organizer

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.llm.PromptMessage
import com.localdoc.ai.data.organizer.FileOrganizerPlanner
import com.localdoc.ai.data.organizer.FolderOrganizerManager
import com.localdoc.ai.data.organizer.OrganizerFileItem
import com.localdoc.ai.data.organizer.PlannedMove
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FolderOrganizerUiState(
    val selectedTreeUri: Uri? = null,
    val folderDisplayName: String = "",
    val scannedFiles: List<OrganizerFileItem> = emptyList(),
    val plannedMoves: List<PlannedMove> = emptyList(),
    val smartKeywords: Boolean = true,
    val flatFolders: Boolean = false,
    val isScanning: Boolean = false,
    val isAiRefining: Boolean = false,
    val isMoving: Boolean = false,
    val moveProgress: Float = 0f,
    val moveStatusText: String = "",
    val undoAvailableCount: Int = 0,
    val modelLoaded: Boolean = false,
    val feedbackMessage: String? = null
) {
    val selectedCount: Int get() = plannedMoves.count { it.selected }
}

@HiltViewModel
class FolderOrganizerViewModel @Inject constructor(
    private val organizerManager: FolderOrganizerManager,
    private val llamaEngine: LlamaEngine,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        FolderOrganizerUiState(undoAvailableCount = organizerManager.getLastUndoBatch()?.records?.size ?: 0)
    )
    val uiState: StateFlow<FolderOrganizerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            llamaEngine.status.collect { status ->
                _uiState.update { it.copy(modelLoaded = status.isModelLoaded) }
            }
        }
    }

    fun onFolderPicked(uri: Uri) {
        organizerManager.persistTreePermission(uri)
        val displayName = uri.lastPathSegment
            ?.substringAfterLast(':')
            ?.ifBlank { "Selected Folder" }
            ?: "Selected Folder"
        _uiState.update {
            it.copy(
                selectedTreeUri = uri,
                folderDisplayName = displayName,
                scannedFiles = emptyList(),
                plannedMoves = emptyList()
            )
        }
        scanFolder()
    }

    fun scanFolder() {
        val uri = _uiState.value.selectedTreeUri ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true, feedbackMessage = null) }
            organizerManager.scanDirectFiles(uri)
                .onSuccess { files ->
                    val state = _uiState.value
                    val plan = FileOrganizerPlanner.buildPlan(
                        items = files,
                        smartKeywords = state.smartKeywords,
                        flatFolders = state.flatFolders
                    )
                    _uiState.update {
                        it.copy(
                            scannedFiles = files,
                            plannedMoves = plan,
                            isScanning = false,
                            feedbackMessage = if (files.isEmpty()) {
                                "No top-level files found to organize in this folder."
                            } else {
                                "Found ${files.size} file(s). Review the plan before moving."
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isScanning = false,
                            feedbackMessage = "Scan failed: ${err.message}"
                        )
                    }
                }
        }
    }

    fun toggleSmartKeywords(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                smartKeywords = enabled,
                plannedMoves = FileOrganizerPlanner.buildPlan(state.scannedFiles, enabled, state.flatFolders)
            )
        }
    }

    fun toggleFlatFolders(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                flatFolders = enabled,
                plannedMoves = FileOrganizerPlanner.buildPlan(state.scannedFiles, state.smartKeywords, enabled)
            )
        }
    }

    fun toggleItemSelected(documentId: String) {
        _uiState.update { state ->
            state.copy(
                plannedMoves = state.plannedMoves.map { move ->
                    if (move.item.documentId == documentId) move.copy(selected = !move.selected) else move
                }
            )
        }
    }

    fun setAllSelected(selected: Boolean) {
        _uiState.update { state ->
            state.copy(plannedMoves = state.plannedMoves.map { it.copy(selected = selected) })
        }
    }

    fun refinePlanWithAi() {
        val state = _uiState.value
        if (!state.modelLoaded || state.plannedMoves.isEmpty() || state.isAiRefining) return
        viewModelScope.launch {
            _uiState.update { it.copy(isAiRefining = true) }
            val subset = state.plannedMoves.take(25)
            val fileList = subset.joinToString("\n") { "- ${it.item.name} (currently: ${it.targetFolder})" }
            val prompt = listOf(
                PromptMessage(
                    MessageRole.SYSTEM,
                    "You organize phone files into clean short folder names (e.g. Finance, Work, Study, Photos, Books, Archives). " +
                        "Output ONLY a valid JSON object mapping each exact filename to a short folder name."
                ),
                PromptMessage(
                    MessageRole.USER,
                    "Suggest cleaner folder names for these files:\n$fileList\n\nReturn JSON only."
                )
            )
            val inference = settingsRepository.getCurrentSettings().inference.copy(temperature = 0.2f)
            val buffer = StringBuilder()
            var errorMsg: String? = null

            llamaEngine.generateStream(prompt, inference, maxNewTokens = 320).collect { evt ->
                if (evt.token.isNotEmpty()) buffer.append(evt.token)
                if (evt.error != null) errorMsg = evt.error
            }

            if (errorMsg != null) {
                _uiState.update {
                    it.copy(isAiRefining = false, feedbackMessage = "AI refine failed: $errorMsg")
                }
                return@launch
            }

            val (refined, count) = FileOrganizerPlanner.applyAiSuggestions(
                currentPlan = _uiState.value.plannedMoves,
                rawModelOutput = buffer.toString()
            )
            _uiState.update {
                it.copy(
                    plannedMoves = refined,
                    isAiRefining = false,
                    feedbackMessage = if (count > 0) {
                        "AI updated $count folder suggestion(s). Review before moving."
                    } else {
                        "Kept current smart plan (AI did not suggest changes)."
                    }
                )
            }
        }
    }

    fun applyMoves() {
        val state = _uiState.value
        val uri = state.selectedTreeUri ?: return
        if (state.isMoving || state.selectedCount == 0) return

        viewModelScope.launch {
            _uiState.update { it.copy(isMoving = true, moveProgress = 0f, moveStatusText = "Preparing…") }
            val result = organizerManager.executeMoves(uri, state.plannedMoves) { done, total, name ->
                _uiState.update {
                    it.copy(
                        moveProgress = if (total > 0) done.toFloat() / total.toFloat() else 0f,
                        moveStatusText = "Moving $done/$total: $name"
                    )
                }
            }
            val msg = buildString {
                append("Moved ${result.movedCount} file(s).")
                if (result.failedCount > 0) append(" ${result.failedCount} failed.")
                if (result.errors.isNotEmpty()) append(" (${result.errors.first()})")
            }
            _uiState.update {
                it.copy(
                    isMoving = false,
                    moveStatusText = "",
                    undoAvailableCount = organizerManager.getLastUndoBatch()?.records?.size ?: 0,
                    feedbackMessage = msg
                )
            }
            scanFolder()
        }
    }

    fun undoLastMove() {
        viewModelScope.launch {
            _uiState.update { it.copy(isMoving = true, moveStatusText = "Restoring files…") }
            val result = organizerManager.undoLastBatch()
            _uiState.update {
                it.copy(
                    isMoving = false,
                    moveStatusText = "",
                    undoAvailableCount = 0,
                    feedbackMessage = "Restored ${result.movedCount} file(s)" +
                        if (result.failedCount > 0) " (${result.failedCount} failed)" else "."
                )
            }
            if (_uiState.value.selectedTreeUri != null) scanFolder()
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
