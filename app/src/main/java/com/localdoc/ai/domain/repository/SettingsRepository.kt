package com.localdoc.ai.domain.repository

import com.localdoc.ai.domain.model.AppSettings
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    fun observeSettings(): Flow<AppSettings>
    suspend fun getCurrentSettings(): AppSettings
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setUseDynamicColors(enabled: Boolean)
    suspend fun setContextWindow(contextWindow: Int)
    suspend fun setTemperature(temperature: Float)
    suspend fun setTopP(topP: Float)
    suspend fun setRepeatPenalty(repeatPenalty: Float)
    suspend fun setCpuThreads(threads: Int)
    suspend fun setMaxNewTokens(maxNewTokens: Int)
    suspend fun setSystemPrompt(prompt: String)
    suspend fun setAutoClearKvOnLowRam(enabled: Boolean)
    suspend fun setEnableOcrFallback(enabled: Boolean)
    suspend fun setEnableOnlineTools(enabled: Boolean)
    suspend fun setEnableAgentTools(enabled: Boolean)
    suspend fun setAgentMaxSteps(steps: Int)
    suspend fun resetInferenceDefaults()
    suspend fun updateInference(settings: InferenceSettings)
}
