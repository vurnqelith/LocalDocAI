package com.localdoc.ai.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.localdoc.ai.core.memory.MemoryMonitor
import com.localdoc.ai.core.util.CpuTopology
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.domain.model.AppSettings
import com.localdoc.ai.domain.model.LlmEngineStatus
import com.localdoc.ai.domain.model.RamSnapshot
import com.localdoc.ai.domain.model.ThemeMode
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val coreInfo: CpuTopology.CoreInfo = CpuTopology.detect(),
    val ramSnapshot: RamSnapshot = RamSnapshot(),
    val llmStatus: LlmEngineStatus = LlmEngineStatus(),
    val totalChunksIndexed: Int = 0,
    val feedbackMessage: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val documentRepository: DocumentRepository,
    private val llamaEngine: LlamaEngine,
    memoryMonitor: MemoryMonitor
) : ViewModel() {

    private val coreInfo = CpuTopology.detect()
    private val totalChunks = MutableStateFlow(0)
    private val feedback = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            totalChunks.value = documentRepository.getTotalChunkCount()
        }
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.observeSettings(),
        memoryMonitor.ramSnapshot,
        llamaEngine.status,
        totalChunks,
        feedback
    ) { settings, ram, llm, chunks, msg ->
        SettingsUiState(
            settings = settings,
            coreInfo = coreInfo,
            ramSnapshot = ram,
            llmStatus = llm,
            totalChunksIndexed = chunks,
            feedbackMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState(coreInfo = coreInfo)
    )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setDynamicColors(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setUseDynamicColors(enabled) }
    }

    fun setContextWindow(value: Int) {
        viewModelScope.launch { settingsRepository.setContextWindow(value) }
    }

    fun setTemperature(value: Float) {
        viewModelScope.launch { settingsRepository.setTemperature(value) }
    }

    fun setTopP(value: Float) {
        viewModelScope.launch { settingsRepository.setTopP(value) }
    }

    fun setRepeatPenalty(value: Float) {
        viewModelScope.launch { settingsRepository.setRepeatPenalty(value) }
    }

    fun setCpuThreads(value: Int) {
        viewModelScope.launch { settingsRepository.setCpuThreads(value) }
    }

    fun setMaxNewTokens(value: Int) {
        viewModelScope.launch { settingsRepository.setMaxNewTokens(value) }
    }

    fun setSystemPrompt(prompt: String) {
        viewModelScope.launch { settingsRepository.setSystemPrompt(prompt) }
    }

    fun setAutoClearKvOnLowRam(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setAutoClearKvOnLowRam(enabled) }
    }

    fun setEnableOcrFallback(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setEnableOcrFallback(enabled) }
    }

    fun setEnableOnlineTools(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnableOnlineTools(enabled)
            feedback.value = if (enabled) {
                "Online Web Tools enabled (free DuckDuckGo/Wikipedia search & URL reader)."
            } else {
                "Online Web Tools turned OFF — app is strictly offline again."
            }
        }
    }

    fun setEnableAgentTools(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setEnableAgentTools(enabled) }
    }

    fun setAgentMaxSteps(steps: Int) {
        viewModelScope.launch { settingsRepository.setAgentMaxSteps(steps) }
    }

    fun clearKvCacheNow() {
        llamaEngine.clearKvCache(fullReset = true)
        feedback.value = "KV cache cleared."
    }

    fun resetDefaults() {
        viewModelScope.launch {
            settingsRepository.resetInferenceDefaults()
            feedback.value = "Inference settings reset to 6GB RAM defaults."
        }
    }

    fun clearFeedback() {
        feedback.value = null
    }
}
