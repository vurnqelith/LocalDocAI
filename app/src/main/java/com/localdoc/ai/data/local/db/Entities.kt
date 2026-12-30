package com.localdoc.ai.data.local.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.IndexingStatus
import com.localdoc.ai.domain.model.MessageRole

@Entity(
    tableName = "documents",
    indices = [Index(value = ["added_at"]), Index(value = ["status"])]
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "uri_string") val uriString: String,
    val format: DocumentFormat,
    @ColumnInfo(name = "file_size_bytes") val fileSizeBytes: Long,
    @ColumnInfo(name = "page_count") val pageCount: Int = 0,
    @ColumnInfo(name = "chunk_count") val chunkCount: Int = 0,
    @ColumnInfo(name = "ocr_pages_count") val ocrPagesCount: Int = 0,
    @ColumnInfo(name = "embedding_backend") val embeddingBackend: String = "",
    val status: IndexingStatus = IndexingStatus.PENDING,
    @ColumnInfo(name = "indexing_progress") val indexingProgress: Float = 0f,
    @ColumnInfo(name = "indexing_stage") val indexingStage: String = "Queued",
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "last_opened_at") val lastOpenedAt: Long
)

@Entity(
    tableName = "document_pages",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["document_id", "page_number"])]
)
data class DocumentPageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "document_id") val documentId: Long,
    @ColumnInfo(name = "page_number") val pageNumber: Int,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String,
    val text: String,
    @ColumnInfo(name = "is_ocr_extracted") val isOcrExtracted: Boolean
)

@Entity(
    tableName = "document_chunks",
    foreignKeys = [
        ForeignKey(
            entity = DocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["document_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["document_id"]), Index(value = ["document_id", "chunk_index"])]
)
data class ChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "document_id") val documentId: Long,
    @ColumnInfo(name = "document_title") val documentTitle: String,
    @ColumnInfo(name = "chunk_index") val chunkIndex: Int,
    @ColumnInfo(name = "page_number") val pageNumber: Int,
    @ColumnInfo(name = "chapter_title") val chapterTitle: String,
    val content: String,
    @ColumnInfo(name = "token_count") val tokenCount: Int,
    @ColumnInfo(name = "embedding", typeAffinity = ColumnInfo.BLOB) val embedding: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChunkEntity) return false
        return id == other.id && documentId == other.documentId && chunkIndex == other.chunkIndex
    }

    override fun hashCode(): Int = 31 * id.hashCode() + chunkIndex
}

@Entity(
    tableName = "local_models",
    indices = [Index(value = ["is_active"])]
)
data class LocalModelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "source_uri_string") val sourceUriString: String,
    @ColumnInfo(name = "local_file_path") val localFilePath: String,
    @ColumnInfo(name = "file_size_bytes") val fileSizeBytes: Long,
    val architecture: String,
    val quantization: String,
    @ColumnInfo(name = "parameter_count") val parameterCount: Long,
    @ColumnInfo(name = "training_context_length") val trainingContextLength: Int,
    @ColumnInfo(name = "chat_template_preview") val chatTemplatePreview: String,
    @ColumnInfo(name = "is_active") val isActive: Boolean,
    @ColumnInfo(name = "added_at") val addedAt: Long
)

@Entity(
    tableName = "chat_sessions",
    indices = [Index(value = ["updated_at"])]
)
data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "document_ids_json") val documentIds: List<Long>,
    @ColumnInfo(name = "document_titles_summary") val documentTitlesSummary: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["session_id", "created_at"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    val role: MessageRole,
    val content: String,
    @ColumnInfo(name = "citations_json") val citations: List<CitationSource>,
    @ColumnInfo(name = "is_streaming") val isStreaming: Boolean,
    @ColumnInfo(name = "tokens_per_second") val tokensPerSecond: Float,
    @ColumnInfo(name = "created_at") val createdAt: Long
)
