package com.localdoc.ai.data.embedding

import java.text.Normalizer

/**
 * Pure-Kotlin BERT / all-MiniLM-L6-v2 WordPiece tokenizer.
 * Produces input_ids, attention_mask, and token_type_ids with [CLS] and [SEP] framing.
 */
class WordPieceTokenizer(
    private val vocab: Map<String, Int>,
    private val maxSeqLength: Int = DEFAULT_MAX_SEQ_LENGTH
) {
    private val clsId: Int = vocab[CLS_TOKEN] ?: 101
    private val sepId: Int = vocab[SEP_TOKEN] ?: 102
    private val unkId: Int = vocab[UNK_TOKEN] ?: 100
    private val padId: Int = vocab[PAD_TOKEN] ?: 0

    val vocabSize: Int get() = vocab.size

    data class TokenizedInput(
        val inputIds: LongArray,
        val attentionMask: LongArray,
        val tokenTypeIds: LongArray
    )

    fun tokenize(text: String): TokenizedInput {
        val wordTokens = basicTokenize(text)
        val pieceIds = mutableListOf<Int>()
        pieceIds.add(clsId)

        val contentLimit = (maxSeqLength - 2).coerceAtLeast(1)
        outer@ for (word in wordTokens) {
            if (pieceIds.size - 1 >= contentLimit) break
            val subIds = wordPieceTokenize(word)
            for (id in subIds) {
                if (pieceIds.size - 1 >= contentLimit) break@outer
                pieceIds.add(id)
            }
        }
        pieceIds.add(sepId)

        val length = pieceIds.size
        val inputIds = LongArray(length)
        val attentionMask = LongArray(length)
        val tokenTypeIds = LongArray(length)
        for (i in 0 until length) {
            inputIds[i] = pieceIds[i].toLong()
            attentionMask[i] = 1L
            tokenTypeIds[i] = 0L
        }
        return TokenizedInput(inputIds, attentionMask, tokenTypeIds)
    }

    private fun basicTokenize(raw: String): List<String> {
        val lowered = stripAccents(raw.lowercase())
        val tokens = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                tokens.add(current.toString())
                current.setLength(0)
            }
        }

        for (c in lowered) {
            when {
                c.isWhitespace() || isControl(c) -> flush()
                isPunctuation(c) -> {
                    flush()
                    tokens.add(c.toString())
                }
                else -> current.append(c)
            }
        }
        flush()
        return tokens
    }

    private fun wordPieceTokenize(word: String): List<Int> {
        if (word.length > MAX_INPUT_CHARS_PER_WORD) {
            return listOf(unkId)
        }
        vocab[word]?.let { return listOf(it) }

        val output = mutableListOf<Int>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var matchedId: Int? = null
            while (start < end) {
                val substr = if (start == 0) {
                    word.substring(start, end)
                } else {
                    "##" + word.substring(start, end)
                }
                val id = vocab[substr]
                if (id != null) {
                    matchedId = id
                    break
                }
                end--
            }
            if (matchedId == null) {
                return listOf(unkId)
            }
            output.add(matchedId)
            start = end
        }
        return output
    }

    private fun stripAccents(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(normalized.length)
        for (c in normalized) {
            if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun isControl(c: Char): Boolean {
        if (c == '\t' || c == '\n' || c == '\r') return false
        val type = Character.getType(c)
        return type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    private fun isPunctuation(c: Char): Boolean {
        val code = c.code
        if ((code in 33..47) || (code in 58..64) || (code in 91..96) || (code in 123..126)) {
            return true
        }
        val type = Character.getType(c)
        return type == Character.CONNECTOR_PUNCTUATION.toInt() ||
            type == Character.DASH_PUNCTUATION.toInt() ||
            type == Character.END_PUNCTUATION.toInt() ||
            type == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
            type == Character.INITIAL_QUOTE_PUNCTUATION.toInt() ||
            type == Character.OTHER_PUNCTUATION.toInt() ||
            type == Character.START_PUNCTUATION.toInt()
    }

    companion object {
        const val DEFAULT_MAX_SEQ_LENGTH = 256
        private const val MAX_INPUT_CHARS_PER_WORD = 100
        private const val CLS_TOKEN = "[CLS]"
        private const val SEP_TOKEN = "[SEP]"
        private const val UNK_TOKEN = "[UNK]"
        private const val PAD_TOKEN = "[PAD]"

        fun fromVocabLines(lines: Sequence<String>, maxSeqLength: Int = DEFAULT_MAX_SEQ_LENGTH): WordPieceTokenizer {
            val map = HashMap<String, Int>(32768)
            var idx = 0
            lines.forEach { raw ->
                val token = raw.trimEnd('\r', '\n')
                if (token.isNotEmpty() || idx == 0) {
                    map[token] = idx++
                }
            }
            return WordPieceTokenizer(map, maxSeqLength)
        }
    }
}
