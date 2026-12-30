package com.localdoc.ai.domain.usecase

import android.content.Context
import android.net.Uri
import com.localdoc.ai.core.storage.UriUtils
import com.localdoc.ai.data.worker.IndexingScheduler
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.repository.DocumentRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class ImportDocumentUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val documentRepository: DocumentRepository,
    private val indexingScheduler: IndexingScheduler
) {
    suspend operator fun invoke(uri: Uri): Result<Long> = runCatching {
        UriUtils.takePersistableReadPermission(context, uri)
        val resolver = context.contentResolver
        val fileName = UriUtils.queryDisplayName(resolver, uri)
        val mimeType = resolver.getType(uri)
        val format = DocumentFormat.fromFileNameAndMime(fileName, mimeType)
            ?: error("Unsupported format for '$fileName'. Supported: PDF, EPUB, DOCX, TXT, MD, CSV, HTML.")
        val sizeBytes = UriUtils.queryFileSize(resolver, uri)
        val title = fileName.substringBeforeLast('.').ifBlank { fileName }

        val docId = documentRepository.insertPendingDocument(
            title = title,
            fileName = fileName,
            uriString = uri.toString(),
            format = format,
            fileSizeBytes = sizeBytes
        )
        indexingScheduler.enqueue(docId)
        docId
    }
}
