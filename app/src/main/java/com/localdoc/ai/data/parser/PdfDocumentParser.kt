package com.localdoc.ai.data.parser

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.localdoc.ai.domain.model.DocumentFormat
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Parses digital and scanned PDFs page-by-page using PdfBox-Android.
 * When a page yields fewer than MIN_SELECTABLE_CHARS (indicative of a scanned image page),
 * it renders that single page to a bounded-DPI Bitmap, runs offline Google ML Kit OCR,
 * and immediately recycles the Bitmap to keep peak RAM minimal on 6GB devices.
 */
@Singleton
class PdfDocumentParser @Inject constructor(
    @ApplicationContext private val context: Context
) : DocumentParser {

    override val supportedFormats: Set<DocumentFormat> = setOf(DocumentFormat.PDF)

    override suspend fun parse(
        uri: Uri,
        fileName: String,
        enableOcrFallback: Boolean,
        onProgress: suspend (progress: Float, stage: String) -> Unit
    ): ParsedDocument = withContext(Dispatchers.IO) {
        val pages = mutableListOf<ParsedPage>()
        var ocrCount = 0
        val titleFallback = fileName.substringBeforeLast('.').ifBlank { "PDF Document" }
        var docTitle = titleFallback

        val recognizer = if (enableOcrFallback) {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        } else {
            null
        }

        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(stream).use { document ->
                    docTitle = document.documentInformation?.title?.takeIf { it.isNotBlank() } ?: titleFallback
                    val totalPages = document.numberOfPages.coerceAtLeast(0)
                    val stripper = PDFTextStripper().apply {
                        sortByPosition = true
                    }
                    val renderer = if (enableOcrFallback) PDFRenderer(document) else null
                    val outlineChapters = extractOutlinePageMap(document)
                    var currentChapter = "Section 1"

                    for (pageIdx in 0 until totalPages) {
                        coroutineContext.ensureActive()
                        val pageNum = pageIdx + 1
                        outlineChapters[pageNum]?.let { currentChapter = it }

                        stripper.startPage = pageNum
                        stripper.endPage = pageNum
                        val extractedText = stripper.getText(document).cleanExtractedText()

                        if (extractedText.length < MIN_SELECTABLE_CHARS && renderer != null && recognizer != null) {
                            onProgress(
                                pageIdx.toFloat() / totalPages.coerceAtLeast(1),
                                "Running offline OCR on page $pageNum of $totalPages..."
                            )
                            val ocrText = runOcrOnPage(renderer, recognizer, pageIdx)
                            if (ocrText.isNotBlank()) {
                                ocrCount++
                                pages.add(
                                    ParsedPage(
                                        pageNumber = pageNum,
                                        chapterTitle = currentChapter,
                                        text = ocrText,
                                        isOcrExtracted = true
                                    )
                                )
                            } else if (extractedText.isNotBlank()) {
                                pages.add(
                                    ParsedPage(
                                        pageNumber = pageNum,
                                        chapterTitle = currentChapter,
                                        text = extractedText,
                                        isOcrExtracted = false
                                    )
                                )
                            }
                        } else if (extractedText.isNotBlank()) {
                            onProgress(
                                pageIdx.toFloat() / totalPages.coerceAtLeast(1),
                                "Reading page $pageNum of $totalPages..."
                            )
                            pages.add(
                                ParsedPage(
                                    pageNumber = pageNum,
                                    chapterTitle = currentChapter,
                                    text = extractedText,
                                    isOcrExtracted = false
                                )
                            )
                        }
                    }
                }
            } ?: error("Cannot open PDF URI: $uri")
        } catch (e: CancellationException) {
            throw e
        } finally {
            recognizer?.close()
        }

        ParsedDocument(
            title = docTitle,
            pages = pages,
            ocrPagesCount = ocrCount
        )
    }

    private suspend fun runOcrOnPage(
        renderer: PDFRenderer,
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        pageIndex: Int
    ): String {
        var bitmap: Bitmap? = null
        return try {
            // 160 DPI GRAYSCALE balances OCR legibility with ~2-3 MB RAM footprint per page
            bitmap = renderer.renderImageWithDPI(pageIndex, OCR_RENDER_DPI, ImageType.RGB)
            val scaled = scaleDownIfTooLarge(bitmap, maxDim = 1800)
            val inputImage = InputImage.fromBitmap(scaled, 0)
            val result = recognizer.process(inputImage).await()
            if (scaled !== bitmap) {
                scaled.recycle()
            }
            result.text.cleanExtractedText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ""
        } finally {
            bitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    private fun scaleDownIfTooLarge(src: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(src.width, src.height)
        if (largest <= maxDim) return src
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (src.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private fun extractOutlinePageMap(document: PDDocument): Map<Int, String> {
        val map = mutableMapOf<Int, String>()
        val root = document.documentCatalog?.documentOutline ?: return map
        var node = root.firstChild
        var safety = 0
        while (node != null && safety < 250) {
            safety++
            val title = node.title?.trim().orEmpty()
            val destPage = runCatching { node.findDestinationPage(document) }.getOrNull()
            if (title.isNotBlank() && destPage != null) {
                val pageIdx = document.pages.indexOf(destPage)
                if (pageIdx >= 0) {
                    map.putIfAbsent(pageIdx + 1, title.take(80))
                }
            }
            node = node.nextSibling
        }
        return map
    }

    private fun String.cleanExtractedText(): String {
        return this
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("[ \\t\\x0B\\f]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    companion object {
        private const val MIN_SELECTABLE_CHARS = 35
        private const val OCR_RENDER_DPI = 150f
    }
}
