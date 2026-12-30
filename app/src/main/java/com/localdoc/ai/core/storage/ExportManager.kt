package com.localdoc.ai.core.storage

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatSession
import com.localdoc.ai.domain.model.MessageRole
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Exports chat transcripts and generated summaries locally to Markdown (.md) or PDF (.pdf)
 * via Android's built-in PdfDocument and FileProvider — zero cloud or proprietary SDKs.
 */
@Singleton
class ExportManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    suspend fun exportToMarkdown(
        session: ChatSession,
        messages: List<ChatMessage>,
        targetUri: Uri? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val md = buildMarkdownTranscript(session, messages)
            val safeName = Formatters.sanitizeFileName(session.title)
            val file = File(exportDir(), "${safeName}_${System.currentTimeMillis()}.md")
            file.writeText(md, Charsets.UTF_8)
            if (targetUri != null) {
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    out.write(md.toByteArray(Charsets.UTF_8))
                }
            }
            file
        }
    }

    suspend fun exportToPdf(
        session: ChatSession,
        messages: List<ChatMessage>,
        targetUri: Uri? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = Formatters.sanitizeFileName(session.title)
            val file = File(exportDir(), "${safeName}_${System.currentTimeMillis()}.pdf")
            val pdfDocument = PdfDocument()

            val pageWidth = 595 // A4 points
            val pageHeight = 842
            val margin = 42f
            val contentWidth = (pageWidth - margin * 2).toInt()

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(18, 28, 45)
                textSize = 18f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(95, 108, 128)
                textSize = 9.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val rolePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 104, 156)
                textSize = 11f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(32, 36, 42)
                textSize = 10.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val citationPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(80, 92, 110)
                textSize = 8.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
            }
            val rulePaint = Paint().apply {
                color = Color.rgb(215, 222, 232)
                strokeWidth = 1f
            }

            var pageNumber = 1
            var page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            var canvas = page.canvas
            var y = margin

            fun newPageIfNeeded(requiredHeight: Float) {
                if (y + requiredHeight > pageHeight - margin) {
                    pdfDocument.finishPage(page)
                    pageNumber++
                    page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                    canvas = page.canvas
                    y = margin
                }
            }

            // Header
            canvas.drawText(session.title.take(60), margin, y + 16f, titlePaint)
            y += 28f
            val subtitle = "LocalDoc AI Export • Sources: ${session.documentTitlesSummary} • ${Formatters.formatDateTime(System.currentTimeMillis())}"
            val metaLayout = StaticLayout.Builder.obtain(subtitle, 0, subtitle.length, metaPaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build()
            canvas.save()
            canvas.translate(margin, y)
            metaLayout.draw(canvas)
            canvas.restore()
            y += metaLayout.height + 10f
            canvas.drawLine(margin, y, pageWidth - margin, y, rulePaint)
            y += 18f

            messages.filter { it.role != MessageRole.SYSTEM }.forEach { msg ->
                val roleLabel = when (msg.role) {
                    MessageRole.USER -> "You"
                    MessageRole.ASSISTANT -> "LocalDoc AI"
                    MessageRole.SYSTEM -> "System"
                }
                rolePaint.color = if (msg.role == MessageRole.USER) Color.rgb(40, 118, 86) else Color.rgb(0, 104, 156)

                val bodyLayout = StaticLayout.Builder.obtain(msg.content, 0, msg.content.length, bodyPaint, contentWidth)
                    .setLineSpacing(2.5f, 1.1f)
                    .build()

                // Draw role header + body slices across pages cleanly
                newPageIfNeeded(28f)
                canvas.drawText("$roleLabel  •  ${Formatters.formatDateTime(msg.createdAt)}", margin, y + 11f, rolePaint)
                y += 18f

                var startLine = 0
                while (startLine < bodyLayout.lineCount) {
                    val available = pageHeight - margin - y
                    if (available < 20f) {
                        newPageIfNeeded(pageHeight.toFloat())
                    }
                    val usable = pageHeight - margin - y
                    val sliceTop = bodyLayout.getLineTop(startLine)
                    var endLine = startLine
                    while (endLine < bodyLayout.lineCount &&
                        (bodyLayout.getLineBottom(endLine) - sliceTop) <= usable
                    ) {
                        endLine++
                    }
                    if (endLine == startLine) endLine = startLine + 1
                    val sliceBottom = bodyLayout.getLineBottom(endLine - 1)
                    canvas.save()
                    canvas.clipRect(margin, y, pageWidth - margin, y + (sliceBottom - sliceTop))
                    canvas.translate(margin, y - sliceTop)
                    bodyLayout.draw(canvas)
                    canvas.restore()
                    y += (sliceBottom - sliceTop) + 6f
                    startLine = endLine
                    if (startLine < bodyLayout.lineCount) {
                        newPageIfNeeded(pageHeight.toFloat())
                    }
                }

                if (msg.citations.isNotEmpty()) {
                    val citText = "Sources: " + msg.citations.joinToString(" | ") {
                        "${it.documentTitle} (p.${it.pageNumber}, ${it.chapterTitle})"
                    }
                    val citLayout = StaticLayout.Builder.obtain(citText, 0, citText.length, citationPaint, contentWidth).build()
                    newPageIfNeeded(citLayout.height + 8f)
                    canvas.save()
                    canvas.translate(margin, y)
                    citLayout.draw(canvas)
                    canvas.restore()
                    y += citLayout.height + 8f
                }

                y += 12f
                newPageIfNeeded(12f)
                canvas.drawLine(margin, y, pageWidth - margin, y, rulePaint)
                y += 14f
            }

            pdfDocument.finishPage(page)

            FileOutputStream(file).use { out ->
                pdfDocument.writeTo(out)
            }
            if (targetUri != null) {
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    pdfDocument.writeTo(out)
                }
            }
            pdfDocument.close()
            file
        }
    }

    fun buildShareIntent(file: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildMarkdownTranscript(session: ChatSession, messages: List<ChatMessage>): String {
        return buildString {
            appendLine("# ${session.title}")
            appendLine()
            appendLine("> Exported from **LocalDoc AI** (100% Offline)  ")
            appendLine("> Documents: ${session.documentTitlesSummary}  ")
            appendLine("> Date: ${Formatters.formatDateTime(System.currentTimeMillis())}")
            appendLine()
            appendLine("---")
            appendLine()
            messages.filter { it.role != MessageRole.SYSTEM }.forEach { msg ->
                val speaker = if (msg.role == MessageRole.USER) "User" else "LocalDoc AI"
                appendLine("### $speaker *(${Formatters.formatDateTime(msg.createdAt)})*")
                appendLine()
                appendLine(msg.content)
                appendLine()
                if (msg.citations.isNotEmpty()) {
                    appendLine("**Sources:**")
                    msg.citations.forEach { cit ->
                        appendLine("- **${cit.documentTitle}** — Page ${cit.pageNumber}, *${cit.chapterTitle}*")
                    }
                    appendLine()
                }
                appendLine("---")
                appendLine()
            }
        }
    }

    private fun exportDir(): File {
        return File(context.cacheDir, "exports").apply { mkdirs() }
    }
}
