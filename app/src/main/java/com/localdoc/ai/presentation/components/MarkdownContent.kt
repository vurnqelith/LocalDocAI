package com.localdoc.ai.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localdoc.ai.domain.model.CitationSource

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullet(val text: String) : MdBlock
    data class NumberedItem(val index: String, val text: String) : MdBlock
    data class CodeBlock(val language: String, val code: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Divider : MdBlock
}

/**
 * Zero-dependency Compose Markdown & GFM Table renderer with interactive clickable
 * inline citations (e.g. `[Page 14]`, `[Chapter 3]`) that open the exact source passage.
 */
@Suppress("DEPRECATION")
@Composable
fun MarkdownContent(
    markdown: String,
    citations: List<CitationSource>,
    onCitationClick: (CitationSource) -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val dividerColor = MaterialTheme.colorScheme.outlineVariant

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }
                    val annotated = remember(block.text, citations, primaryColor, codeBg) {
                        buildInlineAnnotated(block.text, citations, primaryColor, codeBg)
                    }
                    Spacer(Modifier.height(2.dp))
                    ClickableText(
                        text = annotated,
                        style = style.copy(color = textColor, fontWeight = FontWeight.Bold),
                        onClick = { offset ->
                            handleCitationTap(annotated, offset, citations, onCitationClick)
                        }
                    )
                }

                is MdBlock.Paragraph -> {
                    val annotated = remember(block.text, citations, primaryColor, codeBg) {
                        buildInlineAnnotated(block.text, citations, primaryColor, codeBg)
                    }
                    ClickableText(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = textColor,
                            lineHeight = 22.sp
                        ),
                        onClick = { offset ->
                            handleCitationTap(annotated, offset, citations, onCitationClick)
                        }
                    )
                }

                is MdBlock.Bullet -> {
                    val annotated = remember(block.text, citations, primaryColor, codeBg) {
                        buildInlineAnnotated(block.text, citations, primaryColor, codeBg)
                    }
                    Row(modifier = Modifier.padding(start = 6.dp)) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            color = primaryColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(16.dp)
                        )
                        ClickableText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = textColor,
                                lineHeight = 21.sp
                            ),
                            onClick = { offset ->
                                handleCitationTap(annotated, offset, citations, onCitationClick)
                            }
                        )
                    }
                }

                is MdBlock.NumberedItem -> {
                    val annotated = remember(block.text, citations, primaryColor, codeBg) {
                        buildInlineAnnotated(block.text, citations, primaryColor, codeBg)
                    }
                    Row(modifier = Modifier.padding(start = 4.dp)) {
                        Text(
                            text = "${block.index}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = primaryColor,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.widthIn(min = 22.dp)
                        )
                        ClickableText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = textColor,
                                lineHeight = 21.sp
                            ),
                            onClick = { offset ->
                                handleCitationTap(annotated, offset, citations, onCitationClick)
                            }
                        )
                    }
                }

                is MdBlock.Quote -> {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp),
                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.25f))
                    ) {
                        Text(
                            text = block.text,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                is MdBlock.CodeBlock -> {
                    Surface(
                        color = codeBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(12.dp)
                        ) {
                            if (block.language.isNotBlank()) {
                                Text(
                                    text = block.language.uppercase(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = primaryColor,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                            Text(
                                text = block.code,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp
                                ),
                                color = textColor
                            )
                        }
                    }
                }

                is MdBlock.Table -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, dividerColor),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            // Header row
                            Row(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(vertical = 8.dp)
                            ) {
                                block.headers.forEach { cell ->
                                    Text(
                                        text = cell,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = textColor,
                                        modifier = Modifier
                                            .widthIn(min = 96.dp, max = 200.dp)
                                            .padding(horizontal = 10.dp)
                                    )
                                }
                            }
                            HorizontalDivider(color = dividerColor)
                            block.rows.forEachIndexed { rIdx, row ->
                                Row(modifier = Modifier.padding(vertical = 7.dp)) {
                                    block.headers.indices.forEach { cIdx ->
                                        Text(
                                            text = row.getOrElse(cIdx) { "" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = textColor,
                                            modifier = Modifier
                                                .widthIn(min = 96.dp, max = 200.dp)
                                                .padding(horizontal = 10.dp)
                                        )
                                    }
                                }
                                if (rIdx < block.rows.lastIndex) {
                                    HorizontalDivider(color = dividerColor.copy(alpha = 0.5f))
                                }
                            }
                        }
                    }
                }

                MdBlock.Divider -> {
                    HorizontalDivider(
                        color = dividerColor,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

private const val CITATION_TAG = "CITATION"

private fun handleCitationTap(
    annotated: AnnotatedString,
    offset: Int,
    citations: List<CitationSource>,
    onCitationClick: (CitationSource) -> Unit
) {
    val hit = annotated.getStringAnnotations(tag = CITATION_TAG, start = offset, end = offset)
        .firstOrNull() ?: return
    val idx = hit.item.toIntOrNull() ?: return
    citations.getOrNull(idx)?.let(onCitationClick)
}

private val INLINE_TOKEN_REGEX = Regex(
    """(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*|\[(?:[^\]]*(?:Page|Chapter|Section|Rows)[^\]]*)\])""",
    RegexOption.IGNORE_CASE
)

private fun buildInlineAnnotated(
    raw: String,
    citations: List<CitationSource>,
    primaryColor: Color,
    codeBg: Color
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(raw)) {
        if (match.range.first > cursor) {
            append(raw.substring(cursor, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(token.removeSurrounding("**"))
                pop()
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBg,
                        fontSize = 12.sp
                    )
                )
                append(" ${token.removeSurrounding("`")} ")
                pop()
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(token.removeSurrounding("*"))
                pop()
            }
            token.startsWith("[") && token.endsWith("]") -> {
                val matchedIdx = findMatchingCitationIndex(token, citations)
                if (matchedIdx != null) {
                    pushStringAnnotation(tag = CITATION_TAG, annotation = matchedIdx.toString())
                    pushStyle(
                        SpanStyle(
                            color = primaryColor,
                            fontWeight = FontWeight.SemiBold,
                            background = primaryColor.copy(alpha = 0.14f)
                        )
                    )
                    append(token)
                    pop()
                    pop()
                } else {
                    pushStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Medium))
                    append(token)
                    pop()
                }
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < raw.length) {
        append(raw.substring(cursor))
    }
}

private fun findMatchingCitationIndex(label: String, citations: List<CitationSource>): Int? {
    if (citations.isEmpty()) return null
    val pageNum = Regex("Page\\s+(\\d+)", RegexOption.IGNORE_CASE).find(label)?.groupValues?.get(1)?.toIntOrNull()
    if (pageNum != null) {
        val exact = citations.indexOfFirst { it.pageNumber == pageNum }
        if (exact >= 0) return exact
    }
    val inner = label.removeSurrounding("[", "]").trim().lowercase()
    val chapterHit = citations.indexOfFirst {
        it.chapterTitle.isNotBlank() && inner.contains(it.chapterTitle.lowercase().take(12))
    }
    if (chapterHit >= 0) return chapterHit
    return 0
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").lines()
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    val bulletRegex = Regex("^[-*•]\\s+(.+)$")
    val numberedRegex = Regex("^(\\d+)\\.\\s+(.+)$")
    val headingRegex = Regex("^(#{1,4})\\s+(.+)$")
    val dividerRegex = Regex("^(-{3,}|\\*{3,}|_{3,})$")

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // Fenced code block
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < lines.size) i++
            blocks.add(MdBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            continue
        }

        // GFM Table
        if (trimmed.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().contains("---")) {
            val headers = splitTableRow(trimmed)
            val rows = mutableListOf<List<String>>()
            i += 2
            while (i < lines.size && lines[i].trim().startsWith("|")) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            blocks.add(MdBlock.Table(headers, rows))
            continue
        }

        if (dividerRegex.matches(trimmed)) {
            blocks.add(MdBlock.Divider)
            i++
            continue
        }

        val hMatch = headingRegex.matchEntire(trimmed)
        if (hMatch != null) {
            blocks.add(MdBlock.Heading(hMatch.groupValues[1].length, hMatch.groupValues[2]))
            i++
            continue
        }

        if (trimmed.startsWith("> ")) {
            blocks.add(MdBlock.Quote(trimmed.removePrefix("> ").trim()))
            i++
            continue
        }

        val bMatch = bulletRegex.matchEntire(trimmed)
        if (bMatch != null) {
            blocks.add(MdBlock.Bullet(bMatch.groupValues[1]))
            i++
            continue
        }

        val nMatch = numberedRegex.matchEntire(trimmed)
        if (nMatch != null) {
            blocks.add(MdBlock.NumberedItem(nMatch.groupValues[1], nMatch.groupValues[2]))
            i++
            continue
        }

        // Merge consecutive plain lines into one paragraph
        val pBuf = StringBuilder(trimmed)
        i++
        while (i < lines.size) {
            val next = lines[i].trim()
            if (next.isEmpty() || next.startsWith("```") || next.startsWith("|") ||
                next.startsWith("> ") || headingRegex.matches(next) ||
                bulletRegex.matches(next) || numberedRegex.matches(next) ||
                dividerRegex.matches(next)
            ) {
                break
            }
            pBuf.append(" ").append(next)
            i++
        }
        blocks.add(MdBlock.Paragraph(pBuf.toString()))
    }
    return blocks
}

private fun splitTableRow(row: String): List<String> {
    return row.trim().removeSurrounding("|").split("|").map { it.trim() }
}
