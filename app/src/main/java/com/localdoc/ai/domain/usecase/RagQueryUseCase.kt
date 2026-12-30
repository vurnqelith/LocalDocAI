package com.localdoc.ai.domain.usecase

import com.localdoc.ai.core.util.TokenEstimator
import com.localdoc.ai.data.embedding.OnnxEmbeddingEngine
import com.localdoc.ai.data.embedding.VectorSearchEngine
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.llm.PromptMessage
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.repository.DocumentRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

data class RagStreamUpdate(
    val accumulatedText: String,
    val citations: List<CitationSource>,
    val isFinished: Boolean = false,
    val tokensPerSecond: Float = 0f,
    val error: String? = null
)

/**
 * Performs 100% local Retrieval-Augmented Generation across 1..N selected documents:
 *  1. Embeds user question with ONNX all-MiniLM-L6-v2 (or lexical fallback)
 *  2. Runs cosine similarity top-K retrieval over stored Room FloatArray chunks
 *  3. Fits retrieved excerpts + recent chat history strictly within the contextWindow budget
 *  4. Streams token-by-token responses with clickable inline [Page X] / [Chapter Y] citations
 */
class RagQueryUseCase @Inject constructor(
    private val documentRepository: DocumentRepository,
    private val embeddingEngine: OnnxEmbeddingEngine,
    private val vectorSearchEngine: VectorSearchEngine,
    private val llamaEngine: LlamaEngine
) {
    fun execute(
        question: String,
        documentIds: List<Long>,
        recentHistory: List<ChatMessage>,
        settings: InferenceSettings
    ): Flow<RagStreamUpdate> = flow {
        val allChunks = documentRepository.getChunksForDocuments(documentIds)
        if (allChunks.isEmpty()) {
            emit(
                RagStreamUpdate(
                    accumulatedText = "",
                    citations = emptyList(),
                    isFinished = true,
                    error = "No indexed text found for the selected document(s). Wait for indexing to complete."
                )
            )
            return@flow
        }

        val queryEmbedding = embeddingEngine.embed(question)
        val multiDoc = documentIds.size > 1
        val topK = if (settings.contextWindow >= 3072) 6 else 4
        val scored = vectorSearchEngine.searchTopK(queryEmbedding, allChunks, topK = topK)

        // Reserve room for system prompt, question, brief history, and generated reply
        val replyReserve = settings.maxNewTokens.coerceIn(256, settings.contextWindow / 2)
        val systemTokens = TokenEstimator.estimateTokens(settings.systemPrompt)
        val questionTokens = TokenEstimator.estimateTokens(question) + 64
        val contextBudget = (settings.contextWindow - replyReserve - systemTokens - questionTokens - 180)
            .coerceAtLeast(320)

        val citations = mutableListOf<CitationSource>()
        val contextBuilder = StringBuilder()
        var usedTokens = 0

        for ((idx, scoredChunk) in scored.withIndex()) {
            val c = scoredChunk.chunk
            val label = buildString {
                if (multiDoc) append("${c.documentTitle} | ")
                append("Page ${c.pageNumber}")
                if (c.chapterTitle.isNotBlank()) append(" | ${c.chapterTitle}")
            }
            val block = "[$label]\n${c.content}\n\n"
            val blockTokens = TokenEstimator.estimateTokens(block)
            if (usedTokens + blockTokens > contextBudget && idx > 0) break

            val trimmedBlock = if (usedTokens + blockTokens > contextBudget) {
                TokenEstimator.truncateToTokenBudget(block, contextBudget - usedTokens)
            } else {
                block
            }
            contextBuilder.append(trimmedBlock)
            usedTokens += TokenEstimator.estimateTokens(trimmedBlock)

            citations.add(
                CitationSource(
                    chunkId = c.id,
                    documentId = c.documentId,
                    documentTitle = c.documentTitle,
                    pageNumber = c.pageNumber,
                    chapterTitle = c.chapterTitle,
                    snippet = c.content,
                    score = scoredChunk.score
                )
            )
        }

        val promptMessages = mutableListOf<PromptMessage>()
        promptMessages.add(PromptMessage(MessageRole.SYSTEM, settings.systemPrompt))

        // Add up to 2 most recent exchanges if budget permits
        val historyTurns = recentHistory
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .takeLast(4)
        var historyBudget = 220
        for (turn in historyTurns.asReversed()) {
            val compact = TokenEstimator.truncateToTokenBudget(turn.content, 90)
            val cost = TokenEstimator.estimateTokens(compact)
            if (cost <= historyBudget) {
                promptMessages.add(1, PromptMessage(turn.role, compact))
                historyBudget -= cost
            }
        }

        val citationInstruction = if (multiDoc) {
            "When citing, mention the document name and [Page X] or [Chapter Y] matching the excerpts."
        } else {
            "Cite relevant excerpts inline as [Page X] or [Chapter Y]."
        }
        val userPayload = buildString {
            appendLine("Document excerpts:")
            appendLine("---")
            append(contextBuilder.toString().trim())
            appendLine()
            appendLine("---")
            appendLine()
            appendLine("Question: $question")
            appendLine(citationInstruction)
        }
        promptMessages.add(PromptMessage(MessageRole.USER, userPayload))

        val acc = StringBuilder()
        var finalTps = 0f
        var streamError: String? = null

        llamaEngine.generateStream(promptMessages, settings, settings.maxNewTokens).collect { evt ->
            if (evt.token.isNotEmpty()) {
                acc.append(evt.token)
            }
            if (evt.tokensPerSecond > 0f) {
                finalTps = evt.tokensPerSecond
            }
            if (evt.error != null) {
                streamError = evt.error
            }
            emit(
                RagStreamUpdate(
                    accumulatedText = acc.toString(),
                    citations = citations,
                    isFinished = evt.isFinished,
                    tokensPerSecond = finalTps,
                    error = streamError
                )
            )
        }
    }
}
