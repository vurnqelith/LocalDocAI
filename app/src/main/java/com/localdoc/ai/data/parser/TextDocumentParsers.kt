package com.localdoc.ai.data.parser

import android.content.Context
import android.net.Uri
import com.localdoc.ai.domain.model.DocumentFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class TextDocumentParsers @Inject constructor(
    @ApplicationContext private val context: Context
) : DocumentParser {

    override val supportedFormats: Set<DocumentFormat> = setOf(
        DocumentFormat.TXT,
        DocumentFormat.MD,
        DocumentFormat.CSV,
        DocumentFormat.HTML
    )

    override suspend fun parse(
        uri: Uri,
        fileName: String,
        enableOcrFallback: Boolean,
        onProgress: suspend (progress: Float, stage: String) -> Unit
    ): ParsedDocument = withContext(Dispatchers.IO) {
        onProgress(0.2f, "Reading $fileName...")
        val format = DocumentFormat.fromFileNameAndMime(fileName, context.contentResolver.getType(uri))
            ?: DocumentFormat.TXT

        val rawText = context.contentResolver.openInputStream(uri)
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: error("Cannot read URI: $uri")

        onProgress(0.55f, "Structuring ${format.displayLabel} sections...")
        val pages = when (format) {
            DocumentFormat.MD -> parseMarkdown(rawText)
            DocumentFormat.CSV -> parseCsv(rawText, fileName)
            DocumentFormat.HTML -> parseHtml(rawText)
            else -> parsePlainText(rawText)
        }
        val title = when (format) {
            DocumentFormat.HTML -> Jsoup.parse(rawText).title().takeIf { it.isNotBlank() }
                ?: fileName.substringBeforeLast('.')
            DocumentFormat.MD -> Regex("^#\\s+(.+)$", RegexOption.MULTILINE)
                .find(rawText)?.groupValues?.get(1)?.trim()
                ?: fileName.substringBeforeLast('.')
            else -> fileName.substringBeforeLast('.')
        }.ifBlank { fileName }

        ParsedDocument(title = title, pages = pages, ocrPagesCount = 0)
    }

    private suspend fun parsePlainText(raw: String): List<ParsedPage> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val pages = mutableListOf<ParsedPage>()
        val paragraphs = normalized.split(Regex("\\n{2,}"))
        val buf = StringBuilder()
        var pageNum = 1

        for (p in paragraphs) {
            coroutineContext.ensureActive()
            if (buf.length + p.length > 2600 && buf.isNotEmpty()) {
                pages.add(ParsedPage(pageNum, "Section $pageNum", buf.toString().trim()))
                pageNum++
                buf.setLength(0)
            }
            buf.append(p.trim()).append("\n\n")
        }
        if (buf.isNotBlank()) {
            pages.add(ParsedPage(pageNum, "Section $pageNum", buf.toString().trim()))
        }
        return pages
    }

    private suspend fun parseMarkdown(raw: String): List<ParsedPage> {
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n").lines()
        val pages = mutableListOf<ParsedPage>()
        val buf = StringBuilder()
        var currentChapter = "Introduction"
        var pageNum = 1
        val headingRegex = Regex("^(#{1,3})\\s+(.+)$")

        for (line in lines) {
            coroutineContext.ensureActive()
            val match = headingRegex.matchEntire(line.trim())
            if (match != null) {
                if (buf.length >= 600) {
                    pages.add(ParsedPage(pageNum++, currentChapter, buf.toString().trim()))
                    buf.setLength(0)
                }
                currentChapter = match.groupValues[2].trim().take(80)
            }
            buf.append(line).append("\n")
            if (buf.length >= 2800) {
                pages.add(ParsedPage(pageNum++, currentChapter, buf.toString().trim()))
                buf.setLength(0)
            }
        }
        if (buf.isNotBlank()) {
            pages.add(ParsedPage(pageNum, currentChapter, buf.toString().trim()))
        }
        return pages
    }

    private suspend fun parseCsv(raw: String, fileName: String): List<ParsedPage> {
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n").lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val header = parseCsvRow(lines.first())
        val headerMd = "| ${header.joinToString(" | ")} |\n| ${header.joinToString(" | ") { "---" }} |"
        val pages = mutableListOf<ParsedPage>()
        val rowsPerPage = 40
        var pageNum = 1
        val dataRows = lines.drop(1)

        if (dataRows.isEmpty()) {
            return listOf(ParsedPage(1, fileName.substringBeforeLast('.'), headerMd))
        }

        dataRows.chunked(rowsPerPage).forEach { chunk ->
            coroutineContext.ensureActive()
            val sb = StringBuilder(headerMd).append("\n")
            chunk.forEach { row ->
                val cols = parseCsvRow(row)
                sb.append("| ").append(cols.joinToString(" | ")).append(" |\n")
            }
            val startRow = (pageNum - 1) * rowsPerPage + 1
            val endRow = startRow + chunk.size - 1
            pages.add(
                ParsedPage(
                    pageNumber = pageNum,
                    chapterTitle = "Rows $startRow–$endRow",
                    text = sb.toString().trim()
                )
            )
            pageNum++
        }
        return pages
    }

    private fun parseCsvRow(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                    current.append('"')
                    i++
                }
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    result.add(current.toString().trim())
                    current.setLength(0)
                }
                else -> current.append(c)
            }
            i++
        }
        result.add(current.toString().trim())
        return result
    }

    private suspend fun parseHtml(raw: String): List<ParsedPage> {
        val doc = Jsoup.parse(raw)
        doc.select("script, style, noscript, svg, nav, footer").remove()
        val elements = doc.select("h1, h2, h3, h4, p, li, blockquote, pre, tr")
        if (elements.isEmpty()) {
            return parsePlainText(doc.text())
        }
        val pages = mutableListOf<ParsedPage>()
        val buf = StringBuilder()
        var chapter = doc.title().takeIf { it.isNotBlank() }?.take(80) ?: "Content"
        var pageNum = 1

        for (el in elements) {
            coroutineContext.ensureActive()
            val text = el.text().trim()
            if (text.isBlank()) continue
            if (el.tagName().startsWith("h")) {
                if (buf.length >= 600) {
                    pages.add(ParsedPage(pageNum++, chapter, buf.toString().trim()))
                    buf.setLength(0)
                }
                chapter = text.take(80)
                buf.append("## ").append(text).append("\n\n")
            } else if (el.tagName() == "tr") {
                val cells = el.select("th, td").map { it.text().trim() }
                if (cells.isNotEmpty()) {
                    buf.append("| ").append(cells.joinToString(" | ")).append(" |\n")
                }
            } else {
                buf.append(text).append("\n\n")
            }
            if (buf.length >= 2600) {
                pages.add(ParsedPage(pageNum++, chapter, buf.toString().trim()))
                buf.setLength(0)
            }
        }
        if (buf.isNotBlank()) {
            pages.add(ParsedPage(pageNum, chapter, buf.toString().trim()))
        }
        return pages
    }
}
