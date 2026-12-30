package com.localdoc.ai.data.repository

import android.content.Context
import android.net.Uri
import com.localdoc.ai.core.storage.UriUtils
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.data.llm.GgufMetadataParser
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.local.db.LocalModelEntity
import com.localdoc.ai.data.local.db.ModelDao
import com.localdoc.ai.domain.model.LocalModel
import com.localdoc.ai.domain.repository.ModelRepository
import com.localdoc.ai.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ModelRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelDao: ModelDao,
    private val llamaEngine: LlamaEngine,
    private val settingsRepository: SettingsRepository
) : ModelRepository {

    private val modelsDir: File
        get() = File(context.getExternalFilesDir("models") ?: File(context.filesDir, "models"), "").apply {
            mkdirs()
        }

    override fun observeModels(): Flow<List<LocalModel>> =
        modelDao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeActiveModel(): Flow<LocalModel?> =
        modelDao.observeActive().map { it?.toDomain() }

    override suspend fun getActiveModel(): LocalModel? =
        modelDao.getActive()?.toDomain()

    override suspend fun getModelById(id: Long): LocalModel? =
        modelDao.getById(id)?.toDomain()

    override suspend fun inspectModelUri(uri: Uri): Result<LocalModel> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = UriUtils.queryDisplayName(context.contentResolver, uri)
            val fileSize = UriUtils.queryFileSize(context.contentResolver, uri)
            val meta = context.contentResolver.openInputStream(uri)?.use { stream ->
                GgufMetadataParser.parse(stream, fileName)
            } ?: error("Unable to open selected model file.")

            LocalModel(
                displayName = meta.modelName,
                fileName = fileName,
                sourceUriString = uri.toString(),
                localFilePath = "",
                fileSizeBytes = fileSize,
                architecture = meta.architecture,
                quantization = meta.quantization,
                parameterCount = meta.parameterCount,
                trainingContextLength = meta.trainingContextLength,
                chatTemplatePreview = meta.chatTemplate.take(160),
                isActive = false,
                addedAt = System.currentTimeMillis()
            )
        }
    }

    override suspend fun importModelFromUri(
        uri: Uri,
        onProgress: (Float, String) -> Unit
    ): Result<LocalModel> = withContext(Dispatchers.IO) {
        runCatching {
            UriUtils.takePersistableReadPermission(context, uri)
            onProgress(0.02f, "Reading GGUF metadata...")

            val preview = inspectModelUri(uri).getOrThrow()
            val safeFileName = "${System.currentTimeMillis()}_${Formatters.sanitizeFileName(preview.fileName)}"
            val destFile = File(modelsDir, safeFileName)
            val tempFile = File(modelsDir, "$safeFileName.part")

            if (destFile.parentFile?.usableSpace ?: Long.MAX_VALUE < preview.fileSizeBytes + 64L * 1024L * 1024L) {
                error("Insufficient free storage to import ${Formatters.formatBytes(preview.fileSizeBytes)} model.")
            }

            try {
                UriUtils.copyUriToFile(
                    resolver = context.contentResolver,
                    uri = uri,
                    destination = tempFile,
                    expectedBytes = preview.fileSizeBytes
                ) { fraction ->
                    onProgress(0.05f + fraction * 0.90f, "Copying model (${(fraction * 100).toInt()}%)...")
                }

                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }

            val isFirst = modelDao.getActive() == null
            val entity = LocalModelEntity(
                displayName = preview.displayName,
                fileName = preview.fileName,
                sourceUriString = uri.toString(),
                localFilePath = destFile.absolutePath,
                fileSizeBytes = destFile.length(),
                architecture = preview.architecture,
                quantization = preview.quantization,
                parameterCount = preview.parameterCount,
                trainingContextLength = preview.trainingContextLength,
                chatTemplatePreview = preview.chatTemplatePreview,
                isActive = isFirst,
                addedAt = System.currentTimeMillis()
            )
            val insertedId = modelDao.insert(entity)
            val saved = entity.copy(id = insertedId).toDomain()

            if (isFirst) {
                val availBytes = readAvailableRamBytes()
                val recommendedFree = (saved.fileSizeBytes * 0.65).toLong() + 350L * 1024L * 1024L
                if (availBytes >= recommendedFree) {
                    onProgress(0.97f, "Loading model in Low-RAM mmap mode...")
                    val settings = settingsRepository.getCurrentSettings().inference
                    llamaEngine.loadModel(
                        modelId = saved.id,
                        modelName = saved.displayName,
                        modelFilePath = saved.localFilePath,
                        settings = settings,
                        availableRamBytes = availBytes
                    )
                } else {
                    onProgress(0.99f, "Saved! Close background apps before loading (${Formatters.formatBytes(availBytes)} free).")
                }
            }
            onProgress(1f, "Imported")
            saved
        }
    }

    override suspend fun setActiveModel(modelId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = modelDao.getById(modelId) ?: error("Model not found")
            val file = File(entity.localFilePath)
            if (!file.exists()) {
                error("Model file is missing from device storage. Please re-import it.")
            }
            val settings = settingsRepository.getCurrentSettings().inference
            val availBytes = readAvailableRamBytes()
            llamaEngine.loadModel(
                modelId = entity.id,
                modelName = entity.displayName,
                modelFilePath = entity.localFilePath,
                settings = settings,
                availableRamBytes = availBytes
            ).getOrThrow()
            modelDao.setActiveModel(modelId)
        }
    }

    private fun readAvailableRamBytes(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem
    }

    override suspend fun deleteModel(modelId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = modelDao.getById(modelId) ?: return@runCatching
            if (entity.isActive || llamaEngine.status.value.activeModelId == modelId) {
                llamaEngine.unloadModel()
            }
            modelDao.deleteById(modelId)
            val file = File(entity.localFilePath)
            if (file.exists()) file.delete()
            UriUtils.releasePersistableReadPermission(context, entity.sourceUriString)
        }
    }

    private fun LocalModelEntity.toDomain() = LocalModel(
        id = id,
        displayName = displayName,
        fileName = fileName,
        sourceUriString = sourceUriString,
        localFilePath = localFilePath,
        fileSizeBytes = fileSizeBytes,
        architecture = architecture,
        quantization = quantization,
        parameterCount = parameterCount,
        trainingContextLength = trainingContextLength,
        chatTemplatePreview = chatTemplatePreview,
        isActive = isActive,
        addedAt = addedAt
    )
}
