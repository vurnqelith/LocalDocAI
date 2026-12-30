package com.localdoc.ai.core.util

/**
 * Fast zero-allocation approximate token counter tuned for English/code/markdown text
 * processed by SentencePiece/BPE tokenizers (~1 token per 4 chars or 0.75 words).
 */
object TokenEstimator {
    fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        val charsEstimate = (text.length + 3) / 4
        var words = 0
        var inWord = false
        for (c in text) {
            if (c.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                words++
            }
        }
        val wordsEstimate = (words * 1.32f).toInt()
        return maxOf(charsEstimate, wordsEstimate).coerceAtLeast(1)
    }

    fun truncateToTokenBudget(text: String, maxTokens: Int): String {
        if (maxTokens <= 0) return ""
        if (estimateTokens(text) <= maxTokens) return text
        val roughCharLimit = (maxTokens * 3.6f).toInt().coerceAtMost(text.length)
        val cut = text.substring(0, roughCharLimit)
        val lastBoundary = maxOf(cut.lastIndexOf('\n'), cut.lastIndexOf(". "), cut.lastIndexOf(' '))
        val safeEnd = if (lastBoundary > roughCharLimit / 2) lastBoundary else roughCharLimit
        return cut.substring(0, safeEnd).trimEnd()
    }
}
