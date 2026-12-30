package com.localdoc.ai

import com.localdoc.ai.core.util.TokenEstimator
import com.localdoc.ai.data.embedding.VectorSearchEngine
import com.localdoc.ai.data.embedding.WordPieceTokenizer
import com.localdoc.ai.data.llm.GgufMetadataParser
import com.localdoc.ai.data.parser.ParsedPage
import com.localdoc.ai.data.parser.RecursiveTextSplitter
import com.localdoc.ai.domain.model.DocumentChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RagPipelineUnitTest {

    @Test
    fun recursiveSplitter_preservesPageAndChapterMetadataWithOverlap() {
        val splitter = RecursiveTextSplitter()
        val longParagraph = buildString {
            repeat(180) { i ->
                append("Sentence number $i discusses efficient offline document indexing on mobile hardware. ")
            }
        }
        val pages = listOf(
            ParsedPage(pageNumber = 14, chapterTitle = "Chapter 3: Memory Optimization", text = longParagraph)
        )

        val chunks = splitter.splitPages(pages, chunkSizeTokens = 400, overlapTokens = 80)
        assertTrue("Expected multiple chunks for long page, got ${chunks.size}", chunks.size >= 3)
        assertTrue(chunks.all { it.pageNumber == 14 })
        assertTrue(chunks.all { it.chapterTitle == "Chapter 3: Memory Optimization" })
        // Verify overlap exists between consecutive chunks
        val firstTailWords = chunks[0].content.split(Regex("\\s+")).takeLast(12).joinToString(" ")
        assertTrue("Expected overlapping text in chunk 1", chunks[1].content.contains(firstTailWords.take(25)))
    }

    @Test
    fun vectorSearch_ranksClosestNormalizedVectorFirst() {
        val search = VectorSearchEngine()
        val query = floatArrayOf(1f, 0f, 0f, 0f)
        val c1 = DocumentChunk(1, 1, "Doc A", 0, 1, "Ch1", "unrelated", 10, floatArrayOf(0f, 1f, 0f, 0f))
        val c2 = DocumentChunk(2, 1, "Doc A", 1, 2, "Ch1", "exact match", 10, floatArrayOf(0.98f, 0.1f, 0f, 0f))
        val c3 = DocumentChunk(3, 1, "Doc A", 2, 3, "Ch2", "partial match", 10, floatArrayOf(0.5f, 0.5f, 0f, 0f))

        val results = search.searchTopK(query, listOf(c1, c2, c3), topK = 2)
        assertEquals(2, results.size)
        assertEquals(2L, results[0].chunk.id)
        assertEquals(3L, results[1].chunk.id)
        assertTrue(results[0].score > results[1].score)
    }

    @Test
    fun wordPieceTokenizer_addsClsSepAndSplitsSubwords() {
        val vocab = mapOf(
            "[PAD]" to 0, "[UNK]" to 100, "[CLS]" to 101, "[SEP]" to 102,
            "local" to 200, "doc" to 201, "##s" to 202, "un" to 203, "##seen" to 204
        )
        val tok = WordPieceTokenizer(vocab, maxSeqLength = 16)
        val out = tok.tokenize("local docs unseen")

        assertEquals(101L, out.inputIds.first())
        assertEquals(102L, out.inputIds.last())
        assertTrue(out.inputIds.contains(200L))
        assertTrue(out.inputIds.contains(201L))
        assertTrue(out.inputIds.contains(202L))
        assertEquals(out.inputIds.size, out.attentionMask.size)
    }

    @Test
    fun ggufParser_readsHeaderMetadataCorrectly() {
        val baos = ByteArrayOutputStream()
        fun writeIntLE(v: Int) = baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLongLE(v: Long) = baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeLongLE(bytes.size.toLong())
            baos.write(bytes)
        }

        writeIntLE(0x46554747) // GGUF magic
        writeIntLE(3)          // version 3
        writeLongLE(10L)       // tensor count
        writeLongLE(4L)        // kv count

        writeStr("general.name"); writeIntLE(8); writeStr("Qwen2.5-1.5B-Instruct")
        writeStr("general.architecture"); writeIntLE(8); writeStr("qwen2")
        writeStr("general.file_type"); writeIntLE(4); writeIntLE(15) // Q4_K_M
        writeStr("qwen2.context_length"); writeIntLE(4); writeIntLE(32768)

        val meta = GgufMetadataParser.parse(ByteArrayInputStream(baos.toByteArray()), "model.gguf")
        assertEquals("Qwen2.5-1.5B-Instruct", meta.modelName)
        assertEquals("qwen2", meta.architecture)
        assertEquals("Q4_K_M", meta.quantization)
        assertEquals(32768, meta.trainingContextLength)
    }

    @Test
    fun tokenEstimator_truncatesWithinBudget() {
        val text = "word ".repeat(600)
        val truncated = TokenEstimator.truncateToTokenBudget(text, maxTokens = 100)
        assertTrue(TokenEstimator.estimateTokens(truncated) <= 125)
        assertTrue(truncated.length < text.length)
    }
}
