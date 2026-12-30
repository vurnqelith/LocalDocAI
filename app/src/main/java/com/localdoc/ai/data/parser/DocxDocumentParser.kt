package com.localdoc.ai.data.parser

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.localdoc.ai.domain.model.DocumentFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Pure-Kotlin OOXML (.docx) parser using Android's XmlPullParser on word/document.xml.
 * Preserves headings as section/chapter titles, tables as Markdown-style rows, and page breaks
 * with a fraction of the RAM/APK cost of Apache POI.
 */
@Singleton
class DocxDocumentParser @Inject constructor(
    @ApplicationContext private val context: Context
) : DocumentParser {

    override val supportedFormats: Set<DocumentFormat> = setOf(DocumentFormat.DOCX)

    override suspend fun parse(
        uri: Uri,
        fileName: String,
        enableOcrFallback: Boolean,
        onProgress: suspend (progress: Float, stage: String) -> Unit
    ): ParsedDocument = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("docx_parse_", ".docx", context.cacheDir)
        try {
            onProgress(0.1f, "Opening Word document...")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
            } ?: error("Cannot open DOCX URI: $uri")

            ZipFile(tempFile).use { zip ->
                val docEntry = zip.getEntry("word/document.xml")
                    ?: error("Invalid DOCX: missing word/document.xml")
                onProgress(0.35f, "Parsing paragraphs, headings, and tables...")
                val pages = zip.getInputStream(docEntry).use { parseDocumentXml(it) }
                onProgress(0.95f, "Finalizing Word document...")
                ParsedDocument(
                    title = fileName.substringBeforeLast('.').ifBlank { "Word Document" },
                    pages = pages,
                    ocrPagesCount = 0
                )
            }
        } finally {
            tempFile.delete()
        }
    }

    private suspend fun parseDocumentXml(input: java.io.InputStream): List<ParsedPage> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)

        val pages = mutableListOf<ParsedPage>()
        val pageBuf = StringBuilder()
        val paragraphBuf = StringBuilder()
        val rowCells = mutableListOf<String>()
        val cellBuf = StringBuilder()

        var pageNumber = 1
        var currentChapter = "Section 1"
        var currentParagraphIsHeading = false
        var insideText = false
        var insideTableCell = false

        fun flushPage() {
            val text = pageBuf.toString().replace(Regex("\\n{3,}"), "\n\n").trim()
            if (text.isNotBlank()) {
                pages.add(
                    ParsedPage(
                        pageNumber = pageNumber++,
                        chapterTitle = currentChapter,
                        text = text,
                        isOcrExtracted = false
                    )
                )
            }
            pageBuf.setLength(0)
        }

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            coroutineContext.ensureActive()
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "w:p" -> {
                            paragraphBuf.setLength(0)
                            currentParagraphIsHeading = false
                        }
                        "w:pStyle" -> {
                            val styleVal = parser.getAttributeValue(null, "w:val").orEmpty().lowercase()
                            if (styleVal.startsWith("heading") || styleVal == "title" || styleVal == "subtitle") {
                                currentParagraphIsHeading = true
                            }
                        }
                        "w:t" -> insideText = true
                        "w:tab" -> {
                            if (insideTableCell) cellBuf.append(" ") else paragraphBuf.append(" ")
                        }
                        "w:br" -> {
                            val brType = parser.getAttributeValue(null, "w:type")
                            if (brType == "page") {
                                flushPage()
                            } else {
                                if (insideTableCell) cellBuf.append("\n") else paragraphBuf.append("\n")
                            }
                        }
                        "w:lastRenderedPageBreak" -> {
                            if (pageBuf.length > 200) {
                                flushPage()
                            }
                        }
                        "w:tr" -> rowCells.clear()
                        "w:tc" -> {
                            insideTableCell = true
                            cellBuf.setLength(0)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (insideText) {
                        val txt = parser.text.orEmpty()
                        if (insideTableCell) cellBuf.append(txt) else paragraphBuf.append(txt)
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "w:t" -> insideText = false
                        "w:p" -> {
                            if (insideTableCell) {
                                if (cellBuf.isNotEmpty()) cellBuf.append(" ")
                            } else {
                                val line = paragraphBuf.toString().trim()
                                if (line.isNotBlank()) {
                                    if (currentParagraphIsHeading) {
                                        currentChapter = line.take(80)
                                        pageBuf.append("## ").append(line).append("\n\n")
                                    } else {
                                        pageBuf.append(line).append("\n\n")
                                    }
                                    // Split very long documents without explicit page breaks into logical ~2500-char pages
                                    if (pageBuf.length >= 2800) {
                                        flushPage()
                                    }
                                }
                            }
                        }
                        "w:tc" -> {
                            insideTableCell = false
                            rowCells.add(cellBuf.toString().replace(Regex("\\s+"), " ").trim())
                        }
                        "w:tr" -> {
                            if (rowCells.any { it.isNotBlank() }) {
                                pageBuf.append("| ").append(rowCells.joinToString(" | ")).append(" |\n")
                            }
                        }
                        "w:tbl" -> pageBuf.append("\n")
                    }
                }
            }
        }
        flushPage()
        return pages
    }
}
