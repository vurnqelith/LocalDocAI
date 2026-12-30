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

        // Initialize embedding engine & sync auto-trim setting asynchronously
        appScope.launch {
            val settings = settingsRepository.getCurrentSettings()
            memoryPressureHandler.autoClearKvEnabled = settings.autoClearKvOnLowRam
            embeddingEngine.initializeIfNeeded()

            // Warm up previously active GGUF model lazily via mmap if file is present
            val activeModel = modelRepository.getActiveModel()
            if (activeModel != null && java.io.File(activeModel.localFilePath).exists()) {
                llamaEngine.loadModel(
                    activeModel.id,
                    activeModel.displayName,
                    activeModel.localFilePath,
                    settings.inference
                )
            }
        }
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
