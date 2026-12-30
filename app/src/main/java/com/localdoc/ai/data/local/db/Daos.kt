package com.localdoc.ai.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.IndexingStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents ORDER BY last_opened_at DESC, added_at DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    fun observeById(documentId: Long): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :documentId LIMIT 1")
    suspend fun getById(documentId: Long): DocumentEntity?

    @Query("SELECT * FROM documents WHERE id IN (:documentIds)")
    suspend fun getByIds(documentIds: List<Long>): List<DocumentEntity>

    @Query("SELECT * FROM documents")
    suspend fun getAll(): List<DocumentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DocumentEntity): Long

    @Query(
        """
        UPDATE documents
        SET status = :status,
            indexing_progress = :progress,
            indexing_stage = :stage,
            error_message = :errorMessage
        WHERE id = :documentId
        """
    )
    suspend fun updateProgress(
        documentId: Long,
        status: IndexingStatus,
        progress: Float,
        stage: String,
        errorMessage: String?
    )

    @Query(
        """
        UPDATE documents
        SET status = :status,
            indexing_progress = 1.0,
            indexing_stage = 'Ready',
            page_count = :pageCount,
            chunk_count = :chunkCount,
            ocr_pages_count = :ocrPagesCount,
            embedding_backend = :embeddingBackend,
            error_message = NULL
        WHERE id = :documentId
        """
    )
    suspend fun markCompleted(
        documentId: Long,
        status: IndexingStatus = IndexingStatus.COMPLETED,
        pageCount: Int,
        chunkCount: Int,
        ocrPagesCount: Int,
        embeddingBackend: String
    )

    @Query("UPDATE documents SET last_opened_at = :timestamp WHERE id = :documentId")
    suspend fun touchLastOpened(documentId: Long, timestamp: Long)

    @Query("DELETE FROM documents WHERE id = :documentId")
    suspend fun deleteById(documentId: Long)

    @Query("DELETE FROM document_pages WHERE document_id = :documentId")
    suspend fun deletePagesForDocument(documentId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPages(pages: List<DocumentPageEntity>)

    @Query("SELECT * FROM document_pages WHERE document_id = :documentId ORDER BY page_number ASC")
    fun observePages(documentId: Long): Flow<List<DocumentPageEntity>>

    @Query("SELECT * FROM document_pages WHERE document_id = :documentId ORDER BY page_number ASC")
    suspend fun getPages(documentId: Long): List<DocumentPageEntity>

    @Transaction
    suspend fun replacePages(documentId: Long, pages: List<DocumentPageEntity>) {
        deletePagesForDocument(documentId)
        insertPages(pages)
    }
}

@Dao
interface ChunkDao {
    @Query("DELETE FROM document_chunks WHERE document_id = :documentId")
    suspend fun deleteForDocument(documentId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(chunks: List<ChunkEntity>)

    @Transaction
    suspend fun replaceForDocument(documentId: Long, chunks: List<ChunkEntity>) {
        deleteForDocument(documentId)
        insertAll(chunks)
    }

    @Query("SELECT * FROM document_chunks WHERE document_id IN (:documentIds) ORDER BY document_id ASC, chunk_index ASC")
    suspend fun getForDocuments(documentIds: List<Long>): List<ChunkEntity>

    @Query("SELECT * FROM document_chunks WHERE id = :chunkId LIMIT 1")
    suspend fun getById(chunkId: Long): ChunkEntity?

    @Query("SELECT COUNT(*) FROM document_chunks")
    suspend fun countAll(): Int
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM local_models ORDER BY is_active DESC, added_at DESC")
    fun observeAll(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE is_active = 1 LIMIT 1")
    fun observeActive(): Flow<LocalModelEntity?>

    @Query("SELECT * FROM local_models WHERE is_active = 1 LIMIT 1")
    suspend fun getActive(): LocalModelEntity?

    @Query("SELECT * FROM local_models WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: LocalModelEntity): Long

    @Query("UPDATE local_models SET is_active = 0")
    suspend fun clearActive()

    @Query("UPDATE local_models SET is_active = 1 WHERE id = :id")
    suspend fun markActive(id: Long)

    @Transaction
    suspend fun setActiveModel(id: Long) {
        clearActive()
        markActive(id)
    }

    @Query("DELETE FROM local_models WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updated_at DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions WHERE document_ids_json = :docIdsJson ORDER BY updated_at DESC LIMIT 1")
    suspend fun findLatestByDocumentIds(docIdsJson: String): ChatSessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(entity: ChatSessionEntity): Long

    @Query("UPDATE chat_sessions SET updated_at = :timestamp WHERE id = :sessionId")
    suspend fun touchSession(sessionId: Long, timestamp: Long)

    @Query("UPDATE chat_sessions SET title = :title, updated_at = :timestamp WHERE id = :sessionId")
    suspend fun renameSession(sessionId: Long, title: String, timestamp: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY created_at ASC, id ASC")
    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE session_id = :sessionId ORDER BY created_at ASC, id ASC")
    suspend fun getMessages(sessionId: Long): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(entity: ChatMessageEntity): Long

    @Query(
        """
        UPDATE chat_messages
        SET content = :content,
            citations_json = :citations,
            is_streaming = :isStreaming,
            tokens_per_second = :tokensPerSecond
        WHERE id = :messageId
        """
    )
    suspend fun updateMessage(
        messageId: Long,
        content: String,
        citations: List<CitationSource>,
        isStreaming: Boolean,
        tokensPerSecond: Float
    )
}
