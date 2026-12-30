package com.localdoc.ai.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.localdoc.ai.core.util.CpuTopology
import com.localdoc.ai.domain.model.AppSettings
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "localdoc_settings"
)

@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val defaultThreads = CpuTopology.detect().recommendedThreads

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLORS = booleanPreferencesKey("dynamic_colors")
        val CONTEXT_WINDOW = intPreferencesKey("context_window")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_P = floatPreferencesKey("top_p")
        val REPEAT_PENALTY = floatPreferencesKey("repeat_penalty")
        val CPU_THREADS = intPreferencesKey("cpu_threads")
        val MAX_NEW_TOKENS = intPreferencesKey("max_new_tokens")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val AUTO_CLEAR_KV_LOW_RAM = booleanPreferencesKey("auto_clear_kv_low_ram")
        val ENABLE_OCR_FALLBACK = booleanPreferencesKey("enable_ocr_fallback")
        val ENABLE_ONLINE_TOOLS = booleanPreferencesKey("enable_online_tools")
        val ENABLE_AGENT_TOOLS = booleanPreferencesKey("enable_agent_tools")
        val AGENT_MAX_STEPS = intPreferencesKey("agent_max_steps")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        val theme = runCatching {
            ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.OLED_DARK.name)
        }.getOrDefault(ThemeMode.OLED_DARK)

        AppSettings(
            themeMode = theme,
            useDynamicColors = prefs[Keys.DYNAMIC_COLORS] ?: true,
            inference = InferenceSettings(
                contextWindow = (prefs[Keys.CONTEXT_WINDOW] ?: InferenceSettings.DEFAULT_CONTEXT_WINDOW)
                    .coerceIn(InferenceSettings.MIN_CONTEXT_WINDOW, InferenceSettings.MAX_CONTEXT_WINDOW),
                temperature = (prefs[Keys.TEMPERATURE] ?: InferenceSettings.DEFAULT_TEMPERATURE)
                    .coerceIn(0f, 2f),
                topP = (prefs[Keys.TOP_P] ?: InferenceSettings.DEFAULT_TOP_P)
                    .coerceIn(0.05f, 1f),
                repeatPenalty = (prefs[Keys.REPEAT_PENALTY] ?: InferenceSettings.DEFAULT_REPEAT_PENALTY)
                    .coerceIn(1f, 2f),
                cpuThreads = (prefs[Keys.CPU_THREADS] ?: defaultThreads)
                    .coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)),
                maxNewTokens = (prefs[Keys.MAX_NEW_TOKENS] ?: InferenceSettings.DEFAULT_MAX_NEW_TOKENS)
                    .coerceIn(64, 2048),
                systemPrompt = prefs[Keys.SYSTEM_PROMPT] ?: InferenceSettings.DEFAULT_SYSTEM_PROMPT
            ),
            autoClearKvOnLowRam = prefs[Keys.AUTO_CLEAR_KV_LOW_RAM] ?: true,
            enableOcrFallback = prefs[Keys.ENABLE_OCR_FALLBACK] ?: true,
            enableOnlineTools = prefs[Keys.ENABLE_ONLINE_TOOLS] ?: false,
            enableAgentTools = prefs[Keys.ENABLE_AGENT_TOOLS] ?: true,
            agentMaxSteps = (prefs[Keys.AGENT_MAX_STEPS] ?: AppSettings.DEFAULT_AGENT_MAX_STEPS)
                .coerceIn(AppSettings.MIN_AGENT_MAX_STEPS, AppSettings.MAX_AGENT_MAX_STEPS)
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUseDynamicColors(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DYNAMIC_COLORS] = enabled }
    }

    suspend fun setContextWindow(value: Int) {
        context.settingsDataStore.edit {
            it[Keys.CONTEXT_WINDOW] = value.coerceIn(
                InferenceSettings.MIN_CONTEXT_WINDOW,
                InferenceSettings.MAX_CONTEXT_WINDOW
            )
        }
    }

    suspend fun setTemperature(value: Float) {
        context.settingsDataStore.edit { it[Keys.TEMPERATURE] = value.coerceIn(0f, 2f) }
    }

    suspend fun setTopP(value: Float) {
        context.settingsDataStore.edit { it[Keys.TOP_P] = value.coerceIn(0.05f, 1f) }
    }

    suspend fun setRepeatPenalty(value: Float) {
        context.settingsDataStore.edit { it[Keys.REPEAT_PENALTY] = value.coerceIn(1f, 2f) }
    }

    suspend fun setCpuThreads(value: Int) {
        context.settingsDataStore.edit {
            it[Keys.CPU_THREADS] = value.coerceIn(1, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        }
    }

    suspend fun setMaxNewTokens(value: Int) {
        context.settingsDataStore.edit { it[Keys.MAX_NEW_TOKENS] = value.coerceIn(64, 2048) }
    }

    suspend fun setSystemPrompt(prompt: String) {
        context.settingsDataStore.edit { it[Keys.SYSTEM_PROMPT] = prompt }
    }

    suspend fun setAutoClearKvOnLowRam(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_CLEAR_KV_LOW_RAM] = enabled }
    }

    suspend fun setEnableOcrFallback(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ENABLE_OCR_FALLBACK] = enabled }
    }

    suspend fun setEnableOnlineTools(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ENABLE_ONLINE_TOOLS] = enabled }
    }

    suspend fun setEnableAgentTools(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ENABLE_AGENT_TOOLS] = enabled }
    }

    suspend fun setAgentMaxSteps(steps: Int) {
        context.settingsDataStore.edit {
            it[Keys.AGENT_MAX_STEPS] = steps.coerceIn(
                AppSettings.MIN_AGENT_MAX_STEPS,
                AppSettings.MAX_AGENT_MAX_STEPS
            )
        }
    }

    suspend fun resetInferenceDefaults() {
        context.settingsDataStore.edit {
            it[Keys.CONTEXT_WINDOW] = InferenceSettings.DEFAULT_CONTEXT_WINDOW
            it[Keys.TEMPERATURE] = InferenceSettings.DEFAULT_TEMPERATURE
            it[Keys.TOP_P] = InferenceSettings.DEFAULT_TOP_P
            it[Keys.REPEAT_PENALTY] = InferenceSettings.DEFAULT_REPEAT_PENALTY
            it[Keys.CPU_THREADS] = defaultThreads
            it[Keys.MAX_NEW_TOKENS] = InferenceSettings.DEFAULT_MAX_NEW_TOKENS
            it[Keys.SYSTEM_PROMPT] = InferenceSettings.DEFAULT_SYSTEM_PROMPT
        }
    }

    suspend fun updateInference(settings: InferenceSettings) {
        context.settingsDataStore.edit {
            it[Keys.CONTEXT_WINDOW] = settings.contextWindow
            it[Keys.TEMPERATURE] = settings.temperature
            it[Keys.TOP_P] = settings.topP
            it[Keys.REPEAT_PENALTY] = settings.repeatPenalty
            it[Keys.CPU_THREADS] = settings.cpuThreads
            it[Keys.MAX_NEW_TOKENS] = settings.maxNewTokens
            it[Keys.SYSTEM_PROMPT] = settings.systemPrompt
        }
    }
}
