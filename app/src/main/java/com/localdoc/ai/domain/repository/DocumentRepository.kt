package com.localdoc.ai.domain.repository

import com.localdoc.ai.domain.model.DocumentChunk
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.DocumentItem
import com.localdoc.ai.domain.model.DocumentPage
import com.localdoc.ai.domain.model.IndexingStatus
import kotlinx.coroutines.flow.Flow

interface DocumentRepository {
    fun observeDocuments(): Flow<List<DocumentItem>>
    fun observeDocument(documentId: Long): Flow<DocumentItem?>
    suspend fun getDocumentById(documentId: Long): DocumentItem?
    suspend fun getDocumentsByIds(documentIds: List<Long>): List<DocumentItem>
    suspend fun insertPendingDocument(
        title: String,
        fileName: String,
        uriString: String,
        format: DocumentFormat,
        fileSizeBytes: Long
    ): Long

    suspend fun updateIndexingProgress(
        documentId: Long,
        status: IndexingStatus,
        progress: Float,
        stage: String,
        errorMessage: String? = null
    )

    suspend fun saveParsedPages(documentId: Long, pages: List<DocumentPage>)
    suspend fun saveChunks(documentId: Long, chunks: List<DocumentChunk>)
    suspend fun completeIndexing(
        documentId: Long,
        pageCount: Int,
        chunkCount: Int,
        ocrPagesCount: Int,
        embeddingBackend: String
    )

    fun observePages(documentId: Long): Flow<List<DocumentPage>>
    suspend fun getPages(documentId: Long): List<DocumentPage>
    suspend fun getChunksForDocuments(documentIds: List<Long>): List<DocumentChunk>
    suspend fun getChunkById(chunkId: Long): DocumentChunk?
    suspend fun touchLastOpened(documentId: Long)
    suspend fun deleteDocument(documentId: Long)
    suspend fun getTotalChunkCount(): Int
    suspend fun reindexAllDocumentsRequested()
}
