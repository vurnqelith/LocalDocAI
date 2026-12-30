package com.localdoc.ai.data.repository

import com.localdoc.ai.core.memory.MemoryPressureHandler
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.local.prefs.SettingsDataStore
import com.localdoc.ai.domain.model.AppSettings
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.ThemeMode
import com.localdoc.ai.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val dataStore: SettingsDataStore,
    private val llamaEngine: LlamaEngine,
    private val memoryPressureHandler: MemoryPressureHandler
) : SettingsRepository {

    override fun observeSettings(): Flow<AppSettings> = dataStore.settingsFlow

    override suspend fun getCurrentSettings(): AppSettings = dataStore.current()

    override suspend fun setThemeMode(mode: ThemeMode) = dataStore.setThemeMode(mode)

    override suspend fun setUseDynamicColors(enabled: Boolean) = dataStore.setUseDynamicColors(enabled)

    override suspend fun setContextWindow(contextWindow: Int) = dataStore.setContextWindow(contextWindow)

    override suspend fun setTemperature(temperature: Float) = dataStore.setTemperature(temperature)

    override suspend fun setTopP(topP: Float) = dataStore.setTopP(topP)

    override suspend fun setRepeatPenalty(repeatPenalty: Float) = dataStore.setRepeatPenalty(repeatPenalty)

    override suspend fun setCpuThreads(threads: Int) {
        dataStore.setCpuThreads(threads)
        llamaEngine.updateThreads(threads)
    }

    override suspend fun setMaxNewTokens(maxNewTokens: Int) = dataStore.setMaxNewTokens(maxNewTokens)

    override suspend fun setSystemPrompt(prompt: String) = dataStore.setSystemPrompt(prompt)

    override suspend fun setAutoClearKvOnLowRam(enabled: Boolean) {
        dataStore.setAutoClearKvOnLowRam(enabled)
        memoryPressureHandler.autoClearKvEnabled = enabled
    }

    override suspend fun setEnableOcrFallback(enabled: Boolean) = dataStore.setEnableOcrFallback(enabled)

    override suspend fun setEnableOnlineTools(enabled: Boolean) = dataStore.setEnableOnlineTools(enabled)

    override suspend fun setEnableAgentTools(enabled: Boolean) = dataStore.setEnableAgentTools(enabled)

    override suspend fun setAgentMaxSteps(steps: Int) = dataStore.setAgentMaxSteps(steps)

    override suspend fun resetInferenceDefaults() = dataStore.resetInferenceDefaults()

    override suspend fun updateInference(settings: InferenceSettings) {
        dataStore.updateInference(settings)
        llamaEngine.updateThreads(settings.cpuThreads)
    }
}
