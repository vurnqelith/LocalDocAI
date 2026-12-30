package com.localdoc.ai.domain.model

import kotlinx.serialization.Serializable

enum class DocumentFormat(val extension: String, val displayLabel: String, val mimeTypes: List<String>) {
    PDF("pdf", "PDF", listOf("application/pdf")),
    EPUB("epub", "EPUB", listOf("application/epub+zip", "application/octet-stream")),
    DOCX("docx", "DOCX", listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document")),
    TXT("txt", "TXT", listOf("text/plain")),
    MD("md", "MD", listOf("text/markdown", "text/x-markdown", "text/plain")),
    CSV("csv", "CSV", listOf("text/csv", "text/comma-separated-values", "application/csv")),
    HTML("html", "HTML", listOf("text/html", "application/xhtml+xml"));

    companion object {
        fun fromFileNameAndMime(fileName: String, mimeType: String?): DocumentFormat? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            when (ext) {
                "pdf" -> return PDF
                "epub" -> return EPUB
                "docx" -> return DOCX
                "txt" -> return TXT
                "md", "markdown" -> return MD
                "csv" -> return CSV
                "html", "htm", "xhtml" -> return HTML
            }
            val normalizedMime = mimeType?.lowercase().orEmpty()
            return entries.firstOrNull { fmt -> fmt.mimeTypes.any { it == normalizedMime } }
        }
    }
}

enum class IndexingStatus {
    PENDING,
    INDEXING,
    PAUSED_LOW_MEMORY,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class DocumentItem(
    val id: Long = 0,
    val title: String,
    val fileName: String,
    val uriString: String,
    val format: DocumentFormat,
    val fileSizeBytes: Long,
    val pageCount: Int,
    val chunkCount: Int,
    val ocrPagesCount: Int,
    val embeddingBackend: String,
    val status: IndexingStatus,
    val indexingProgress: Float,
    val indexingStage: String,
    val errorMessage: String? = null,
    val addedAt: Long,
    val lastOpenedAt: Long
)

data class DocumentPage(
    val id: Long = 0,
    val documentId: Long,
    val pageNumber: Int,
    val chapterTitle: String,
    val text: String,
    val isOcrExtracted: Boolean
)

data class DocumentChunk(
    val id: Long = 0,
    val documentId: Long,
    val documentTitle: String,
    val chunkIndex: Int,
    val pageNumber: Int,
    val chapterTitle: String,
    val content: String,
    val tokenCount: Int,
    val embedding: FloatArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DocumentChunk) return false
        return id == other.id &&
            documentId == other.documentId &&
            chunkIndex == other.chunkIndex
    }

    override fun hashCode(): Int {
        return 31 * id.hashCode() + chunkIndex
    }
}

@Serializable
data class CitationSource(
    val chunkId: Long,
    val documentId: Long,
    val documentTitle: String,
    val pageNumber: Int,
    val chapterTitle: String,
    val snippet: String,
    val score: Float
) {
    fun shortLabel(): String {
        return if (chapterTitle.isNotBlank() && pageNumber > 0) {
            "[Page $pageNumber]"
        } else if (chapterTitle.isNotBlank()) {
            "[$chapterTitle]"
        } else {
            "[Page $pageNumber]"
        }
    }
}
