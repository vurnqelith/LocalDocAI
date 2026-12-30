package com.localdoc.ai

import com.localdoc.ai.core.util.TokenEstimator
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatSession
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.usecase.RagQueryUseCase
import com.localdoc.ai.presentation.reader.ReaderChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneralChatUnitTest {

    @Test
    fun buildGeneralPromptMessages_usesGeneralSystemPromptAndPreservesTurnOrder() {
        val history = listOf(
            ChatMessage(id = 1, sessionId = 1, role = MessageRole.USER, content = "Hi, who are you?"),
            ChatMessage(id = 2, sessionId = 1, role = MessageRole.ASSISTANT, content = "I am LocalDoc AI, running offline!"),
            ChatMessage(id = 3, sessionId = 1, role = MessageRole.USER, content = "What is Kotlin?"),
            ChatMessage(id = 4, sessionId = 1, role = MessageRole.ASSISTANT, content = "Kotlin is a modern JVM/Android language.")
        )
        val settings = InferenceSettings(contextWindow = 2048, maxNewTokens = 512)
        val prompt = RagQueryUseCase.buildGeneralPromptMessages(
            question = "Give me a quick example.",
            recentHistory = history,
            settings = settings
        )

        assertEquals(MessageRole.SYSTEM, prompt.first().role)
        assertEquals(InferenceSettings.DEFAULT_GENERAL_SYSTEM_PROMPT, prompt.first().content)
        assertFalse(prompt.first().content.contains("ONLY the provided document excerpts"))
        assertEquals(6, prompt.size)
        assertEquals("Hi, who are you?", prompt[1].content)
        assertEquals("Kotlin is a modern JVM/Android language.", prompt[4].content)
        assertEquals("Give me a quick example.", prompt.last().content)
    }

    @Test
    fun buildGeneralPromptMessages_slidingWindowDropsOldestTurnsWithin2048Limit() {
        val longChunk = "This is a detailed explanation about offline inference memory mapping. ".repeat(18)
        val history = (1..10).flatMap { idx ->
            listOf(
                ChatMessage(id = idx * 2L - 1, sessionId = 1, role = MessageRole.USER, content = "Turn $idx question: $longChunk"),
                ChatMessage(id = idx * 2L, sessionId = 1, role = MessageRole.ASSISTANT, content = "Turn $idx answer: $longChunk")
            )
        }
        val settings = InferenceSettings(contextWindow = 2048, maxNewTokens = 512)
        val prompt = RagQueryUseCase.buildGeneralPromptMessages(
            question = "Summarize what we just discussed.",
            recentHistory = history,
            settings = settings
        )

        val totalEstimatedTokens = prompt.sumOf { TokenEstimator.estimateTokens(it.content) }
        assertTrue(
            "Expected prompt tokens ($totalEstimatedTokens) to fit inside 2048 minus output reserve",
            totalEstimatedTokens <= 2048 - 512
        )
        assertTrue("Expected oldest turn to be dropped", prompt.none { it.content.startsWith("Turn 1 question:") })
        assertTrue("Expected newest turn to be retained", prompt.any { it.content.startsWith("Turn 10 answer:") })
    }

    @Test
    fun buildGeneralPromptMessages_skipsBlankAndStreamingTurns() {
        val history = listOf(
            ChatMessage(id = 1, sessionId = 1, role = MessageRole.USER, content = "   "),
            ChatMessage(id = 2, sessionId = 1, role = MessageRole.ASSISTANT, content = "Partial...", isStreaming = true),
            ChatMessage(id = 3, sessionId = 1, role = MessageRole.USER, content = "Valid message")
        )
        val prompt = RagQueryUseCase.buildGeneralPromptMessages(
            question = "Follow up",
            recentHistory = history,
            settings = InferenceSettings()
        )
        assertEquals(3, prompt.size) // SYSTEM + Valid message + Follow up
        assertEquals("Valid message", prompt[1].content)
    }

    @Test
    fun buildGeneralPromptMessages_truncatesSingleOversizedTurn() {
        val hugeReply = "word ".repeat(3000)
        val history = listOf(
            ChatMessage(id = 1, sessionId = 1, role = MessageRole.ASSISTANT, content = hugeReply)
        )
        val prompt = RagQueryUseCase.buildGeneralPromptMessages(
            question = "Short follow-up",
            recentHistory = history,
            settings = InferenceSettings(contextWindow = 2048, maxNewTokens = 512)
        )
        assertEquals(3, prompt.size)
        val totalTokens = prompt.sumOf { TokenEstimator.estimateTokens(it.content) }
        assertTrue("Expected truncated turn to fit safely ($totalTokens)", totalTokens <= 2048 - 512)
    }

    @Test
    fun chatSession_isGeneralChatMatchesDocumentIds() {
        val general = ChatSession(1L, "General", emptyList(), "General Chat", 0L, 0L)
        val docChat = ChatSession(2L, "Book", listOf(10L), "Book.pdf", 0L, 0L)
        assertTrue(general.isGeneralChat)
        assertFalse(docChat.isGeneralChat)
    }

    @Test
    fun deriveSessionTitle_collapsesWhitespaceAndTruncatesCleanly() {
        assertEquals("Explain black holes", ReaderChatViewModel.deriveSessionTitle("  Explain\n  black holes  "))
        val longTitle = ReaderChatViewModel.deriveSessionTitle("How does speculative decoding accelerate small quantized language models on Android phones?")
        assertTrue(longTitle.length <= 42)
        assertTrue(longTitle.endsWith("…"))
    }

    @Test
    fun lowRamPlanner_adaptsContextBatchThreadsAndQuantizedKv() {
        val defaults = InferenceSettings(contextWindow = 2048, cpuThreads = 6)

        val ultraLow = com.localdoc.ai.data.llm.LlamaEngine.planForAvailableRam(defaults, 850L * 1024L * 1024L)
        assertEquals(512, ultraLow.contextWindow)
        assertEquals(64, ultraLow.batchSize)
        assertEquals(2, ultraLow.threads)
        assertTrue(ultraLow.useQ8KvCache)
        assertTrue(ultraLow.notice!!.contains("Ultra-Low RAM"))

        val low = com.localdoc.ai.data.llm.LlamaEngine.planForAvailableRam(defaults, 1600L * 1024L * 1024L)
        assertEquals(1024, low.contextWindow)
        assertEquals(64, low.batchSize)
        assertEquals(3, low.threads)
        assertTrue(low.useQ8KvCache)
        assertTrue(low.notice!!.contains("Low-RAM"))

        val healthy = com.localdoc.ai.data.llm.LlamaEngine.planForAvailableRam(defaults, 3200L * 1024L * 1024L)
        assertEquals(2048, healthy.contextWindow)
        assertEquals(128, healthy.batchSize)
        assertEquals(6, healthy.threads)
        assertTrue(healthy.useQ8KvCache)
    }
}
