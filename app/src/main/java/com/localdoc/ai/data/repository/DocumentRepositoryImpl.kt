package com.localdoc.ai.data.repository

import android.content.Context
import com.localdoc.ai.core.storage.UriUtils
import com.localdoc.ai.data.local.db.ChunkDao
import com.localdoc.ai.data.local.db.ChunkEntity
import com.localdoc.ai.data.local.db.DocumentDao
import com.localdoc.ai.data.local.db.DocumentEntity
import com.localdoc.ai.data.local.db.DocumentPageEntity
import com.localdoc.ai.data.worker.IndexingScheduler
import com.localdoc.ai.domain.model.DocumentChunk
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.DocumentItem
import com.localdoc.ai.domain.model.DocumentPage
import com.localdoc.ai.domain.model.IndexingStatus
import com.localdoc.ai.domain.repository.DocumentRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DocumentRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val documentDao: DocumentDao,
    private val chunkDao: ChunkDao,
    private val indexingScheduler: IndexingScheduler
) : DocumentRepository {

    override fun observeDocuments(): Flow<List<DocumentItem>> =
        documentDao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observeDocument(documentId: Long): Flow<DocumentItem?> =
        documentDao.observeById(documentId).map { it?.toDomain() }

    override suspend fun getDocumentById(documentId: Long): DocumentItem? =
        documentDao.getById(documentId)?.toDomain()

    override suspend fun getDocumentsByIds(documentIds: List<Long>): List<DocumentItem> {
        if (documentIds.isEmpty()) return emptyList()
        return documentDao.getByIds(documentIds).map { it.toDomain() }
    }

    override suspend fun insertPendingDocument(
        title: String,
        fileName: String,
        uriString: String,
        format: DocumentFormat,
        fileSizeBytes: Long
    ): Long {
        val now = System.currentTimeMillis()
        return documentDao.insert(
            DocumentEntity(
                title = title,
                fileName = fileName,
                uriString = uriString,
                format = format,
                fileSizeBytes = fileSizeBytes,
                status = IndexingStatus.PENDING,
                indexingProgress = 0f,
                indexingStage = "Queued",
                addedAt = now,
                lastOpenedAt = now
            )
        )
    }

    override suspend fun updateIndexingProgress(
        documentId: Long,
        status: IndexingStatus,
        progress: Float,
        stage: String,
        errorMessage: String?
    ) {
        documentDao.updateProgress(documentId, status, progress, stage, errorMessage)
    }

    override suspend fun saveParsedPages(documentId: Long, pages: List<DocumentPage>) {
        documentDao.replacePages(documentId, pages.map { it.toEntity() })
    }

    override suspend fun saveChunks(documentId: Long, chunks: List<DocumentChunk>) {
        chunkDao.replaceForDocument(documentId, chunks.map { it.toEntity() })
    }

    override suspend fun completeIndexing(
        documentId: Long,
        pageCount: Int,
        chunkCount: Int,
        ocrPagesCount: Int,
        embeddingBackend: String
    ) {
        documentDao.markCompleted(
            documentId = documentId,
            pageCount = pageCount,
            chunkCount = chunkCount,
            ocrPagesCount = ocrPagesCount,
            embeddingBackend = embeddingBackend
        )
    }

    override fun observePages(documentId: Long): Flow<List<DocumentPage>> =
        documentDao.observePages(documentId).map { list -> list.map { it.toDomain() } }

    override suspend fun getPages(documentId: Long): List<DocumentPage> =
        documentDao.getPages(documentId).map { it.toDomain() }

    override suspend fun getChunksForDocuments(documentIds: List<Long>): List<DocumentChunk> {
        if (documentIds.isEmpty()) return emptyList()
        return chunkDao.getForDocuments(documentIds).map { it.toDomain() }
    }

    override suspend fun getChunkById(chunkId: Long): DocumentChunk? =
        chunkDao.getById(chunkId)?.toDomain()

    override suspend fun touchLastOpened(documentId: Long) {
        documentDao.touchLastOpened(documentId, System.currentTimeMillis())
    }

    override suspend fun deleteDocument(documentId: Long) {
        indexingScheduler.cancel(documentId)
        val existing = documentDao.getById(documentId)
        documentDao.deleteById(documentId)
        if (existing != null) {
            UriUtils.releasePersistableReadPermission(context, existing.uriString)
        }
    }

    override suspend fun getTotalChunkCount(): Int = chunkDao.countAll()

    override suspend fun reindexAllDocumentsRequested() {
        val docs = documentDao.getAll()
        docs.forEach { doc ->
            documentDao.updateProgress(doc.id, IndexingStatus.PENDING, 0f, "Queued for re-indexing", null)
            indexingScheduler.enqueue(doc.id)
        }
    }

    private fun DocumentEntity.toDomain() = DocumentItem(
        id = id,
        title = title,
        fileName = fileName,
        uriString = uriString,
        format = format,
        fileSizeBytes = fileSizeBytes,
        pageCount = pageCount,
        chunkCount = chunkCount,
        ocrPagesCount = ocrPagesCount,
        embeddingBackend = embeddingBackend,
        status = status,
        indexingProgress = indexingProgress,
        indexingStage = indexingStage,
        errorMessage = errorMessage,
        addedAt = addedAt,
        lastOpenedAt = lastOpenedAt
    )

    private fun DocumentPageEntity.toDomain() = DocumentPage(
        id = id,
        documentId = documentId,
        pageNumber = pageNumber,
        chapterTitle = chapterTitle,
        text = text,
        isOcrExtracted = isOcrExtracted
    )

    private fun DocumentPage.toEntity() = DocumentPageEntity(
        documentId = documentId,
        pageNumber = pageNumber,
        chapterTitle = chapterTitle,
        text = text,
        isOcrExtracted = isOcrExtracted
    )

    private fun ChunkEntity.toDomain() = DocumentChunk(
        id = id,
        documentId = documentId,
        documentTitle = documentTitle,
        chunkIndex = chunkIndex,
        pageNumber = pageNumber,
        chapterTitle = chapterTitle,
        content = content,
        tokenCount = tokenCount,
        embedding = embedding
    )

    private fun DocumentChunk.toEntity() = ChunkEntity(
        documentId = documentId,
        documentTitle = documentTitle,
        chunkIndex = chunkIndex,
        pageNumber = pageNumber,
        chapterTitle = chapterTitle,
        content = content,
        tokenCount = tokenCount,
        embedding = embedding
    )
}
