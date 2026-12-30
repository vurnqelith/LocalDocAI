package com.localdoc.ai.data.parser

import com.localdoc.ai.core.util.TokenEstimator
import javax.inject.Inject
import javax.inject.Singleton

data class TextChunkDraft(
    val chunkIndex: Int,
    val pageNumber: Int,
    val chapterTitle: String,
    val content: String,
    val tokenCount: Int
)

/**
 * Recursive character text splitter configured for RAG on 6GB RAM Android devices:
 *   - target chunk size: 400 tokens
 *   - overlap between consecutive chunks: 80 tokens
 * Preserves pageNumber and chapterTitle metadata on every emitted chunk so citations
 * remain clickable and exact back to the source passage.
 */
@Singleton
class RecursiveTextSplitter @Inject constructor() {

    private val separators = listOf("\n\n", "\n", ". ", "? ", "! ", "; ", ", ", " ")

    fun splitPages(
        pages: List<ParsedPage>,
        chunkSizeTokens: Int = DEFAULT_CHUNK_TOKENS,
        overlapTokens: Int = DEFAULT_OVERLAP_TOKENS
    ): List<TextChunkDraft> {
        val drafts = mutableListOf<TextChunkDraft>()
        var chunkIdx = 0

        for (page in pages) {
            val cleaned = page.text.trim()
            if (cleaned.isBlank()) continue

            val pieces = recursiveSplit(cleaned, chunkSizeTokens, separatorIndex = 0)
            val merged = mergeWithOverlap(pieces, chunkSizeTokens, overlapTokens)

            for (content in merged) {
                val trimmed = content.trim()
                if (trimmed.length < 15) continue
                drafts.add(
                    TextChunkDraft(
                        chunkIndex = chunkIdx++,
                        pageNumber = page.pageNumber,
                        chapterTitle = page.chapterTitle,
                        content = trimmed,
                        tokenCount = TokenEstimator.estimateTokens(trimmed)
                    )
                )
            }
        }

        return drafts
    }

    private fun recursiveSplit(text: String, maxTokens: Int, separatorIndex: Int): List<String> {
        if (TokenEstimator.estimateTokens(text) <= maxTokens) {
            return listOf(text)
        }
        if (separatorIndex >= separators.size) {
            // Hard character-window fallback for contiguous unbroken text/hashes
            val approxChars = (maxTokens * 3).coerceAtLeast(120)
            return text.chunked(approxChars)
        }

        val sep = separators[separatorIndex]
        if (!text.contains(sep)) {
            return recursiveSplit(text, maxTokens, separatorIndex + 1)
        }

        val segments = text.split(sep)
        val output = mutableListOf<String>()
        for (i in segments.indices) {
            val piece = if (i < segments.lastIndex && sep.isNotBlank()) segments[i] + sep else segments[i]
            if (piece.isBlank()) continue
            if (TokenEstimator.estimateTokens(piece) > maxTokens) {
                output.addAll(recursiveSplit(piece, maxTokens, separatorIndex + 1))
            } else {
                output.add(piece)
            }
        }
        return output
    }

    private fun mergeWithOverlap(
        pieces: List<String>,
        maxTokens: Int,
        overlapTokens: Int
    ): List<String> {
        if (pieces.isEmpty()) return emptyList()
        val chunks = mutableListOf<String>()
        var current = StringBuilder()

        for (piece in pieces) {
            val candidate = if (current.isEmpty()) piece else "${current}${if (current.endsWith("\n") || current.endsWith(" ")) "" else " "}$piece"
            if (current.isNotEmpty() && TokenEstimator.estimateTokens(candidate) > maxTokens) {
                val finished = current.toString().trim()
                if (finished.isNotEmpty()) {
                    chunks.add(finished)
                }
                val overlapTail = takeTrailingTokens(finished, overlapTokens)
                current = StringBuilder()
                if (overlapTail.isNotBlank()) {
                    current.append(overlapTail).append(" ")
                }
                current.append(piece)
            } else {
                current = StringBuilder(candidate)
            }
        }

        val last = current.toString().trim()
        if (last.isNotEmpty()) {
            chunks.add(last)
        }
        return chunks
    }

    private fun takeTrailingTokens(text: String, overlapTokens: Int): String {
        if (overlapTokens <= 0 || text.isBlank()) return ""
        val words = text.split(Regex("\\s+"))
        val approxWords = (overlapTokens * 0.78f).toInt().coerceAtLeast(1)
        return words.takeLast(approxWords).joinToString(" ")
    }

    companion object {
        const val DEFAULT_CHUNK_TOKENS = 400
        const val DEFAULT_OVERLAP_TOKENS = 80
    }
}
