package com.localdoc.ai.data.worker

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.localdoc.ai.core.memory.MemoryPressureHandler
import com.localdoc.ai.core.notifications.IndexingNotificationHelper
import com.localdoc.ai.data.embedding.OnnxEmbeddingEngine
import com.localdoc.ai.data.parser.DocumentParserFactory
import com.localdoc.ai.data.parser.RecursiveTextSplitter
import com.localdoc.ai.domain.model.DocumentChunk
import com.localdoc.ai.domain.model.DocumentPage
import com.localdoc.ai.domain.model.IndexingStatus
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.repository.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Background WorkManager worker that parses PDF/EPUB/DOCX/TXT/MD/CSV/HTML documents,
 * falls back to offline ML Kit OCR for scanned PDF pages, splits text into 400/80-token
 * overlapping chunks, computes 384-d embeddings via ONNX Runtime Mobile (or lexical fallback),
 * and stores everything in Room with live foreground notification + cancel support.
 */
@HiltWorker
class DocumentIndexingWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val documentRepository: DocumentRepository,
    private val settingsRepository: SettingsRepository,
    private val parserFactory: DocumentParserFactory,
    private val textSplitter: RecursiveTextSplitter,
    private val embeddingEngine: OnnxEmbeddingEngine,
    private val notificationHelper: IndexingNotificationHelper,
    private val memoryPressureHandler: MemoryPressureHandler
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val documentId = inputData.getLong(KEY_DOCUMENT_ID, -1L)
        if (documentId <= 0L) return Result.failure()

        val doc = documentRepository.getDocumentById(documentId) ?: return Result.failure()
        val notificationId = NOTIFICATION_BASE_ID + (documentId.toInt() and 0x0FFF)
        val settings = settingsRepository.getCurrentSettings()

        try {
            setForeground(
                notificationHelper.buildForegroundInfo(
                    workId = id,
                    notificationId = notificationId,
                    title = doc.title,
                    stage = "Preparing parser...",
                    progressPercent = 2,
                    indeterminate = true
                )
            )
            documentRepository.updateIndexingProgress(
                documentId,
                IndexingStatus.INDEXING,
                0.02f,
                "Preparing parser..."
            )

            // Phase 1: Parse document (+ automatic offline OCR fallback for scanned PDF pages)
            val parser = parserFactory.parserFor(doc.format)
            val parsed = parser.parse(
                uri = Uri.parse(doc.uriString),
                fileName = doc.fileName,
                enableOcrFallback = settings.enableOcrFallback
            ) { progress, stage ->
                pauseIfCriticalRam(documentId, doc.title, notificationId)
                val scaled = (progress * 0.45f).coerceIn(0.02f, 0.45f)
                reportProgress(documentId, doc.title, notificationId, scaled, stage)
            }

            if (parsed.pages.isEmpty()) {
                documentRepository.updateIndexingProgress(
                    documentId,
                    IndexingStatus.FAILED,
                    0f,
                    "No readable text found",
                    "Document contained no extractable or OCR-readable text."
                )
                return Result.failure(workDataOf(KEY_ERROR to "No readable text found"))
            }

            // Persist raw page text for split-view Reader & citation previews
            val pageModels = parsed.pages.map { p ->
                DocumentPage(
                    documentId = documentId,
                    pageNumber = p.pageNumber,
                    chapterTitle = p.chapterTitle,
                    text = p.text,
                    isOcrExtracted = p.isOcrExtracted
                )
            }
            documentRepository.saveParsedPages(documentId, pageModels)

            // Phase 2: Recursive character splitting (400 tokens, 80-token overlap)
            reportProgress(documentId, parsed.title, notificationId, 0.48f, "Splitting into 400-token chunks...")
            val drafts = textSplitter.splitPages(
                pages = parsed.pages,
                chunkSizeTokens = RecursiveTextSplitter.DEFAULT_CHUNK_TOKENS,
                overlapTokens = RecursiveTextSplitter.DEFAULT_OVERLAP_TOKENS
            )

            // Phase 3: On-device embeddings (batched into Room inserts to bound peak RAM)
            embeddingEngine.initializeIfNeeded()
            val backendLabel = embeddingEngine.currentBackendLabel()
            val batch = ArrayList<DocumentChunk>(CHUNK_INSERT_BATCH)
            val allChunks = ArrayList<DocumentChunk>(drafts.size)
            val totalChunks = drafts.size.coerceAtLeast(1)

            for ((idx, draft) in drafts.withIndex()) {
                if (isStopped) throw CancellationException("Indexing cancelled")
                pauseIfCriticalRam(documentId, parsed.title, notificationId)

                val vector = embeddingEngine.embed(draft.content)
                val chunk = DocumentChunk(
                    documentId = documentId,
                    documentTitle = parsed.title,
                    chunkIndex = draft.chunkIndex,
                    pageNumber = draft.pageNumber,
                    chapterTitle = draft.chapterTitle,
                    content = draft.content,
                    tokenCount = draft.tokenCount,
                    embedding = vector
                )
                allChunks.add(chunk)
                batch.add(chunk)

                if (idx % 4 == 0 || idx == drafts.lastIndex) {
                    val progress = 0.50f + (idx.toFloat() / totalChunks) * 0.48f
                    reportProgress(
                        documentId,
                        parsed.title,
                        notificationId,
                        progress,
                        "Embedding chunk ${idx + 1} / $totalChunks..."
                    )
                }
            }

            documentRepository.saveChunks(documentId, allChunks)
            documentRepository.completeIndexing(
                documentId = documentId,
                pageCount = parsed.pages.size,
                chunkCount = allChunks.size,
                ocrPagesCount = parsed.ocrPagesCount,
                embeddingBackend = backendLabel
            )

            setProgress(workDataOf(KEY_PROGRESS to 1f, KEY_STAGE to "Ready"))
            return Result.success(
                Data.Builder()
                    .putLong(KEY_DOCUMENT_ID, documentId)
                    .putInt("chunks", allChunks.size)
                    .build()
            )
        } catch (ce: CancellationException) {
            documentRepository.updateIndexingProgress(
                documentId,
                IndexingStatus.CANCELLED,
                0f,
                "Cancelled"
            )
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Failed indexing document $documentId", t)
            documentRepository.updateIndexingProgress(
                documentId,
                IndexingStatus.FAILED,
                0f,
                "Indexing failed",
                t.message ?: "Unexpected error while indexing"
            )
            return Result.failure(workDataOf(KEY_ERROR to (t.message ?: "Unknown error")))
        }
    }

    private suspend fun pauseIfCriticalRam(documentId: Long, title: String, notificationId: Int) {
        var waitCycles = 0
        while (memoryPressureHandler.shouldPauseIndexing() && waitCycles < 12 && !isStopped) {
            if (waitCycles == 0) {
                reportProgress(
                    documentId,
                    title,
                    notificationId,
                    progress = -1f,
                    stage = "Paused briefly due to low device RAM..."
                )
                documentRepository.updateIndexingProgress(
                    documentId,
                    IndexingStatus.PAUSED_LOW_MEMORY,
                    0.5f,
                    "Paused (low RAM)"
                )
            }
            delay(1500L)
            waitCycles++
        }
    }

    private suspend fun reportProgress(
        documentId: Long,
        title: String,
        notificationId: Int,
        progress: Float,
        stage: String
    ) {
        val percent = if (progress < 0f) 0 else (progress * 100f).toInt().coerceIn(0, 100)
        setForeground(
            notificationHelper.buildForegroundInfo(
                workId = id,
                notificationId = notificationId,
                title = title,
                stage = stage,
                progressPercent = percent,
                indeterminate = progress < 0f
            )
        )
        if (progress >= 0f) {
            documentRepository.updateIndexingProgress(documentId, IndexingStatus.INDEXING, progress, stage)
            setProgress(workDataOf(KEY_PROGRESS to progress, KEY_STAGE to stage))
        }
    }

    companion object {
        private const val TAG = "DocumentIndexingWorker"
        const val KEY_DOCUMENT_ID = "document_id"
        const val KEY_PROGRESS = "progress"
        const val KEY_STAGE = "stage"
        const val KEY_ERROR = "error"
        private const val CHUNK_INSERT_BATCH = 32
        private const val NOTIFICATION_BASE_ID = 4100
    }
}
