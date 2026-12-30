package com.localdoc.ai.data.parser

import android.net.Uri
import com.localdoc.ai.domain.model.DocumentFormat

data class ParsedPage(
    val pageNumber: Int,
    val chapterTitle: String,
    val text: String,
    val isOcrExtracted: Boolean = false
)

data class ParsedDocument(
    val title: String,
    val pages: List<ParsedPage>,
    val ocrPagesCount: Int
)

interface DocumentParser {
    val supportedFormats: Set<DocumentFormat>

    suspend fun parse(
        uri: Uri,
        fileName: String,
        enableOcrFallback: Boolean,
        onProgress: suspend (progress: Float, stage: String) -> Unit
    ): ParsedDocument
}
