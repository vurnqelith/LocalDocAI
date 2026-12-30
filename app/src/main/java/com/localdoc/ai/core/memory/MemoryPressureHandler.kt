package com.localdoc.ai.core.memory

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.util.Log
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.domain.model.RamPressureLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates Android ComponentCallbacks2 memory trim signals to protect 6GB RAM devices
 * from Android's Low Memory Killer by clearing the LLM KV cache and pausing background indexing.
 */
@Singleton
class MemoryPressureHandler @Inject constructor(
    private val memoryMonitor: MemoryMonitor,
    private val llamaEngine: LlamaEngine
) : ComponentCallbacks2 {

    private val _indexingPausedForLowRam = AtomicBoolean(false)
    private val _lowRamEventMessage = MutableStateFlow<String?>(null)
    val lowRamEventMessage: StateFlow<String?> = _lowRamEventMessage.asStateFlow()

    @Volatile
    var autoClearKvEnabled: Boolean = true

    fun shouldPauseIndexing(): Boolean {
        val snap = memoryMonitor.refreshNow()
        return _indexingPausedForLowRam.get() || snap.pressureLevel == RamPressureLevel.CRITICAL
    }

    fun clearLowRamBanner() {
        _lowRamEventMessage.value = null
        _indexingPausedForLowRam.set(false)
    }

    override fun onTrimMemory(level: Int) {
        val snapshot = memoryMonitor.refreshNow()
        Log.w(TAG, "onTrimMemory(level=$level), avail=${snapshot.availableBytes / (1024 * 1024)} MB")

        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> {
                _indexingPausedForLowRam.set(true)
                if (autoClearKvEnabled && llamaEngine.status.value.isModelLoaded) {
                    llamaEngine.clearKvCache(fullReset = true)
                }
                _lowRamEventMessage.value =
                    "Low RAM detected: KV cache cleared and background indexing paused to keep app stable."
            }

            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> {
                if (autoClearKvEnabled && llamaEngine.status.value.isModelLoaded && !llamaEngine.status.value.isGenerating) {
                    llamaEngine.clearKvCache(fullReset = false)
                }
                _lowRamEventMessage.value =
                    "Memory pressure rising: trimmed idle KV cache."
            }

            level == ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                if (autoClearKvEnabled && llamaEngine.status.value.isModelLoaded && !llamaEngine.status.value.isGenerating) {
                    llamaEngine.clearKvCache(fullReset = false)
                }
            }
        }
    }

    override fun onLowMemory() {
        Log.e(TAG, "onLowMemory() received — aggressive memory trim!")
        _indexingPausedForLowRam.set(true)
        llamaEngine.stopGeneration()
        if (llamaEngine.status.value.isModelLoaded) {
            llamaEngine.clearKvCache(fullReset = true)
        }
        _lowRamEventMessage.value =
            "Critical RAM warning: stopped generation, cleared KV cache, and paused indexing."
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit

    companion object {
        private const val TAG = "MemoryPressureHandler"
    }
}
