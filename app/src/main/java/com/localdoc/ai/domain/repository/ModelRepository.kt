package com.localdoc.ai.domain.repository

import android.net.Uri
import com.localdoc.ai.domain.model.LocalModel
import kotlinx.coroutines.flow.Flow

interface ModelRepository {
    fun observeModels(): Flow<List<LocalModel>>
    fun observeActiveModel(): Flow<LocalModel?>
    suspend fun getActiveModel(): LocalModel?
    suspend fun getModelById(id: Long): LocalModel?
    suspend fun inspectModelUri(uri: Uri): Result<LocalModel>
    suspend fun importModelFromUri(
        uri: Uri,
        onProgress: (Float, String) -> Unit
    ): Result<LocalModel>

    suspend fun setActiveModel(modelId: Long): Result<Unit>
    suspend fun deleteModel(modelId: Long): Result<Unit>
}
