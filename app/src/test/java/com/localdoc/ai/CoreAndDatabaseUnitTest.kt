package com.localdoc.ai

import com.localdoc.ai.core.util.Formatters
import com.localdoc.ai.core.util.TokenEstimator
import com.localdoc.ai.data.embedding.VectorSearchEngine
import com.localdoc.ai.data.embedding.WordPieceTokenizer
import com.localdoc.ai.data.llm.GgufMetadataParser
import com.localdoc.ai.data.local.db.Converters
import com.localdoc.ai.data.parser.ParsedPage
import com.localdoc.ai.data.parser.RecursiveTextSplitter
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.DocumentChunk
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.LocalModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CoreAndDatabaseUnitTest {

    private val converters = Converters()

    @Test
    fun converters_floatArrayRoundTripIsExact() {
        val original = floatArrayOf(0f, -1.5f, 0.12345679f, 3.1415927f, 42f, -0.0001f)
        val blob = converters.floatArrayToByteArray(original)
        assertEquals(original.size * 4, blob.size)
        val restored = converters.byteArrayToFloatArray(blob)
        assertArrayEquals(original, restored, 0f)
    }

    @Test
    fun converters_emptyAndNullEmbeddingsHandled() {
        assertEquals(0, converters.floatArrayToByteArray(null).size)
        assertEquals(0, converters.floatArrayToByteArray(FloatArray(0)).size)
        assertEquals(0, converters.byteArrayToFloatArray(null).size)
        assertEquals(0, converters.byteArrayToFloatArray(ByteArray(0)).size)
    }

    @Test
    fun converters_citationsJsonRoundTrip() {
        val sample = listOf(
            CitationSource(10L, 2L, "Manual.pdf", 14, "Chapter 3", "Snippet text with [brackets]", 0.91f),
            CitationSource(11L, 3L, "Notes.md", 1, "Overview", "Second passage", 0.77f)
        )
        val encoded = converters.fromCitations(sample)
        val decoded = converters.toCitations(encoded)
        assertEquals(sample, decoded)
        assertEquals("[Page 14]", decoded[0].shortLabel())
    }

    @Test
    fun converters_longListRoundTripAndInvalidFallback() {
        val ids = listOf(1L, 5L, 42L)
        assertEquals(ids, converters.toLongList(converters.fromLongList(ids)))
        assertTrue(converters.toLongList("not-json").isEmpty())
        assertTrue(converters.toCitations("not-json").isEmpty())
    }

    @Test
    fun documentFormat_detectsAllSevenSupportedFormats() {
        assertEquals(DocumentFormat.PDF, DocumentFormat.fromFileNameAndMime("book.pdf", null))
        assertEquals(DocumentFormat.EPUB, DocumentFormat.fromFileNameAndMime("novel.EPUB", null))
        assertEquals(DocumentFormat.DOCX, DocumentFormat.fromFileNameAndMime("report.docx", null))
        assertEquals(DocumentFormat.TXT, DocumentFormat.fromFileNameAndMime("notes.txt", null))
        assertEquals(DocumentFormat.MD, DocumentFormat.fromFileNameAndMime("README.md", null))
        assertEquals(DocumentFormat.CSV, DocumentFormat.fromFileNameAndMime("data.csv", null))
        assertEquals(DocumentFormat.HTML, DocumentFormat.fromFileNameAndMime("page.html", null))
        assertEquals(DocumentFormat.HTML, DocumentFormat.fromFileNameAndMime("doc.xhtml", null))
        assertEquals(DocumentFormat.PDF, DocumentFormat.fromFileNameAndMime("noext", "application/pdf"))
        assertNull(DocumentFormat.fromFileNameAndMime("photo.jpg", "image/jpeg"))
    }

    @Test
    fun formatters_bytesParamsAndSanitization() {
        assertEquals("0 B", Formatters.formatBytes(0L))
        assertEquals("1.0 KB", Formatters.formatBytes(1024L))
        assertEquals("1.5 MB", Formatters.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.80 GB", Formatters.formatBytes((2.8 * 1024 * 1024 * 1024).toLong()))
        assertEquals("1.5B", Formatters.formatParameterCount(1_500_000_000L))
        assertEquals("384.0M", Formatters.formatParameterCount(384_000_000L))
        assertEquals("my_doc_v2.md", Formatters.sanitizeFileName("my doc/v2.md"))
    }

    @Test
    fun localModel_2_8GbRamSafetyThreshold() {
        val safe = LocalModel(
            1, "Qwen 1.5B", "q.gguf", "u", "p",
            fileSizeBytes = (1.1 * 1024 * 1024 * 1024).toLong(),
            "qwen2", "Q4_K_M", 1_500_000_000L, 4096, "", true, 0L
        )
        val risky = safe.copy(fileSizeBytes = (3.1 * 1024 * 1024 * 1024).toLong())
        assertFalse(safe.exceeds6GbRamSafeThreshold)
        assertTrue(risky.exceeds6GbRamSafeThreshold)
    }

    @Test
    fun recursiveSplitter_handlesEmptyShortAndHugeUnbrokenText() {
        val splitter = RecursiveTextSplitter()
        assertTrue(splitter.splitPages(listOf(ParsedPage(1, "Ch1", "   "))).isEmpty())
        val shortChunks = splitter.splitPages(listOf(ParsedPage(2, "Intro", "Short valid sentence.")))
        assertEquals(1, shortChunks.size)
        assertEquals(2, shortChunks[0].pageNumber)

        val unbroken = "a".repeat(5000)
        val hardSplit = splitter.splitPages(listOf(ParsedPage(3, "Blob", unbroken)), chunkSizeTokens = 400, overlapTokens = 80)
        assertTrue("Expected unbroken text to split into >= 3 chunks", hardSplit.size >= 3)
    }

    @Test
    fun vectorSearch_handlesEmptyInputsAndExactZeroVector() {
        val engine = VectorSearchEngine()
        val sample = DocumentChunk(1, 1, "Doc", 0, 1, "Ch", "text", 5, floatArrayOf(1f, 0f))
        assertTrue(engine.searchTopK(FloatArray(0), listOf(sample)).isEmpty())
        assertTrue(engine.searchTopK(floatArrayOf(1f, 0f), emptyList()).isEmpty())
        assertEquals(0f, engine.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-5f)
        assertEquals(1f, engine.cosineSimilarity(floatArrayOf(3f, 4f), floatArrayOf(6f, 8f)), 1e-5f)
        assertEquals(0f, engine.cosineSimilarity(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f)), 1e-5f)
    }

    @Test
    fun wordPieceTokenizer_stripsAccentsSplitsPunctuationAndTruncates() {
        val vocab = mapOf(
            "[PAD]" to 0, "[UNK]" to 100, "[CLS]" to 101, "[SEP]" to 102,
            "cafe" to 10, "," to 11, "resume" to 12, "!" to 13
        )
        val tok = WordPieceTokenizer(vocab, maxSeqLength = 5)
        val res = tok.tokenize("Café, résumé! Extra words ignored")
        assertEquals(5, res.inputIds.size)
        assertEquals(101L, res.inputIds[0])
        assertEquals(10L, res.inputIds[1])
        assertEquals(11L, res.inputIds[2])
        assertEquals(12L, res.inputIds[3])
        assertEquals(102L, res.inputIds[4])
    }

    @Test(expected = IllegalArgumentException::class)
    fun ggufParser_rejectsInvalidMagicHeader() {
        val bad = byteArrayOf(0x00, 0x01, 0x02, 0x03, 0x03, 0x00, 0x00, 0x00)
        GgufMetadataParser.parse(ByteArrayInputStream(bad), "fake.gguf")
    }

    @Test
    fun ggufParser_skipsArraysAndInfersQuantAndParamsFromFilename() {
        val baos = ByteArrayOutputStream()
        fun writeIntLE(v: Int) = baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun writeLongLE(v: Long) = baos.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        fun writeStr(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeLongLE(bytes.size.toLong())
            baos.write(bytes)
        }
        writeIntLE(0x46554747)
        writeIntLE(3)
        writeLongLE(1L)
        writeLongLE(2L)
        // Float32 array to skip (type=9, elemType=6, count=4)
        writeStr("dummy.scores"); writeIntLE(9); writeIntLE(6); writeLongLE(4L)
        repeat(4) { writeIntLE(0x3F800000) }
        writeStr("general.architecture"); writeIntLE(8); writeStr("llama")

        val meta = GgufMetadataParser.parse(ByteArrayInputStream(baos.toByteArray()), "Llama-3.2-3B-Instruct-Q4_K_M.gguf")
        assertNotNull(meta)
        assertEquals("llama", meta.architecture)
        assertEquals("Q4_K_M", meta.quantization)
        assertEquals(3_000_000_000L, meta.parameterCount)
    }

    @Test
    fun tokenEstimator_emptyAndNormalText() {
        assertEquals(0, TokenEstimator.estimateTokens(""))
        assertEquals(0, TokenEstimator.estimateTokens("   "))
        assertTrue(TokenEstimator.estimateTokens("Hello offline AI world!") >= 4)
    }
}
