package com.localdoc.ai

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.hilt.work.HiltWorkerFactory
import com.localdoc.ai.core.memory.MemoryPressureHandler
import com.localdoc.ai.core.notifications.IndexingNotificationHelper
import com.localdoc.ai.data.embedding.OnnxEmbeddingEngine
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.domain.repository.ModelRepository
import com.localdoc.ai.domain.repository.SettingsRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class LocalDocApplication : Application(), androidx.work.Configuration.Provider, ComponentCallbacks2 {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var notificationHelper: IndexingNotificationHelper
    @Inject lateinit var memoryPressureHandler: MemoryPressureHandler
    @Inject lateinit var embeddingEngine: OnnxEmbeddingEngine
    @Inject lateinit var modelRepository: ModelRepository
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var llamaEngine: LlamaEngine

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
        notificationHelper.createChannels()

        // Keep startup ultra-lean on low-RAM phones:
        //  1) Initialize ONNX embeddings lazily only when indexing or running RAG search.
        //  2) Only auto-load the last GGUF model if a previous load didn't crash AND free RAM is healthy.
        appScope.launch {
            val settings = settingsRepository.getCurrentSettings()
            memoryPressureHandler.autoClearKvEnabled = settings.autoClearKvOnLowRam

            val guardPrefs = getSharedPreferences(PREFS_CRASH_GUARD, MODE_PRIVATE)
            if (guardPrefs.getBoolean(KEY_LOAD_IN_PROGRESS, false)) {
                guardPrefs.edit().putBoolean(KEY_LOAD_IN_PROGRESS, false).apply()
                android.util.Log.w(
                    "LocalDocApp",
                    "Skipped auto-loading model after previous interrupted load (low RAM protection)."
                )
                return@launch
            }

            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val memInfo = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(memInfo)

            val activeModel = modelRepository.getActiveModel()
            val minFreeToAutoLoad = if (activeModel != null) {
                maxOf(MIN_AUTO_LOAD_FREE_BYTES, (activeModel.fileSizeBytes * 0.75).toLong() + 512L * 1024L * 1024L)
            } else {
                MIN_AUTO_LOAD_FREE_BYTES
            }

            if (activeModel != null &&
                java.io.File(activeModel.localFilePath).exists() &&
                !memInfo.lowMemory &&
                memInfo.availMem >= minFreeToAutoLoad
            ) {
                guardPrefs.edit().putBoolean(KEY_LOAD_IN_PROGRESS, true).commit()
                llamaEngine.loadModel(
                    modelId = activeModel.id,
                    modelName = activeModel.displayName,
                    modelFilePath = activeModel.localFilePath,
                    settings = settings.inference,
                    availableRamBytes = memInfo.availMem
                )
                guardPrefs.edit().putBoolean(KEY_LOAD_IN_PROGRESS, false).apply()
            }
        }
    }

    companion object {
        private const val PREFS_CRASH_GUARD = "localdoc_crash_guard"
        private const val KEY_LOAD_IN_PROGRESS = "model_load_in_progress"
        private const val MIN_AUTO_LOAD_FREE_BYTES = 1800L * 1024L * 1024L // 1.8 GB free required for silent startup warmup
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::memoryPressureHandler.isInitialized) {
            memoryPressureHandler.onTrimMemory(level)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::memoryPressureHandler.isInitialized) {
            memoryPressureHandler.onLowMemory()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::memoryPressureHandler.isInitialized) {
            memoryPressureHandler.onConfigurationChanged(newConfig)
        }
    }
}
