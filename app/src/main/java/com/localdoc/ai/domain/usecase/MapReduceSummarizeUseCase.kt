package com.localdoc.ai.domain.usecase

import com.localdoc.ai.core.util.TokenEstimator
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.llm.PromptMessage
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.DocumentChunk
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.model.SummaryMode
import com.localdoc.ai.domain.repository.DocumentRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Sequential Map-Reduce summarization pipeline engineered specifically for a 2048-token
 * context window on 6GB RAM Android devices:
 *   1. Groups document chunks sequentially into bounded windows (~1000 tokens each).
 *   2. MAP: Summarizes each window independently into concise bullet notes.
 *   3. REDUCE (hierarchical if needed): Combines notes iteratively until they fit a single
 *      context window, then produces the final Executive TL;DR, Chapter Breakdown, or
 *      Key Takeaways with inline [Page X] / [Chapter Y] citations.
 */
class MapReduceSummarizeUseCase @Inject constructor(
    private val documentRepository: DocumentRepository,
    private val llamaEngine: LlamaEngine
) {
    fun summarize(
        documentIds: List<Long>,
        mode: SummaryMode,
        settings: InferenceSettings
    ): Flow<RagStreamUpdate> = flow {
        val chunks = documentRepository.getChunksForDocuments(documentIds)
        if (chunks.isEmpty()) {
            emit(
                RagStreamUpdate(
                    accumulatedText = "",
                    citations = emptyList(),
                    isFinished = true,
                    error = "No indexed content available to summarize yet."
                )
            )
            return@flow
        }

        if (!llamaEngine.status.value.isModelLoaded) {
            emit(
                RagStreamUpdate(
                    accumulatedText = "",
                    citations = emptyList(),
                    isFinished = true,
                    error = "No GGUF model is loaded. Import and activate a model in Model Manager first."
                )
            )
            return@flow
        }

        val windowBudget = (settings.contextWindow - 650).coerceIn(600, 1800)
        val windows = groupIntoWindows(chunks, windowBudget)

        // Representative citations across each window for clickable bottom-sheet previews
        val representativeCitations = windows.take(12).map { win ->
            val first = win.chunks.first()
            CitationSource(
                chunkId = first.id,
                documentId = first.documentId,
                documentTitle = first.documentTitle,
                pageNumber = first.pageNumber,
                chapterTitle = first.chapterTitle,
                snippet = first.content,
                score = 1f
            )
        }

        val reduceSystem = "You are a precise offline summarizer. Be faithful to the text, preserve [Page X] and [Chapter Y] references, and use clean Markdown."

        // Single-window fast path
        if (windows.size == 1) {
            val win = windows.first()
            val prompt = buildFinalPrompt(mode, win.text, windowLabel = win.label)
            streamFinalSummary(reduceSystem, prompt, settings, representativeCitations).collect { emit(it) }
            return@flow
        }

        // MAP phase: sequential bounded summarization
        val mapSummaries = mutableListOf<String>()
        for ((idx, win) in windows.withIndex()) {
            emit(
                RagStreamUpdate(
                    accumulatedText = "*Summarizing section ${idx + 1} of ${windows.size} (${win.label})...*",
                    citations = representativeCitations,
                    isFinished = false
                )
            )

            val mapPrompt = """
                Summarize the main facts, arguments, and takeaways from this excerpt in 3–5 concise bullet points.
                Keep key names, figures, and cite [${win.label}] where helpful.

                Excerpt:
                ${win.text}
            """.trimIndent()

            val note = runBlockingStreamToText(
                system = reduceSystem,
                user = mapPrompt,
                settings = settings.copy(temperature = 0.35f),
                maxTokens = 220
            )
            if (note.error != null) {
                emit(RagStreamUpdate("", representativeCitations, isFinished = true, error = note.error))
                return@flow
            }
            mapSummaries.add("### ${win.label}\n${note.text.trim()}")
        }

        // Hierarchical fold if intermediate notes still exceed context window
        var combined = mapSummaries
        var round = 1
        while (TokenEstimator.estimateTokens(combined.joinToString("\n\n")) > windowBudget && combined.size > 1 && round <= 3) {
            val folded = mutableListOf<String>()
            val groupBuf = StringBuilder()
            var groupCount = 0
            for (note in combined) {
                if (groupBuf.isNotEmpty() && TokenEstimator.estimateTokens(groupBuf.toString() + "\n\n" + note) > windowBudget) {
                    emit(
                        RagStreamUpdate(
                            accumulatedText = "*Condensing summary notes (pass $round, group ${++groupCount})...*",
                            citations = representativeCitations,
                            isFinished = false
                        )
                    )
                    val condensed = runBlockingStreamToText(
                        system = reduceSystem,
                        user = "Condense these section notes into crisp, factual bullet points while keeping [Page X] references:\n\n$groupBuf",
                        settings = settings.copy(temperature = 0.35f),
                        maxTokens = 260
                    )
                    if (condensed.error != null) {
                        emit(RagStreamUpdate("", representativeCitations, isFinished = true, error = condensed.error))
                        return@flow
                    }
                    folded.add(condensed.text.trim())
                    groupBuf.setLength(0)
                }
                groupBuf.append(note).append("\n\n")
            }
            if (groupBuf.isNotEmpty()) {
                val condensed = runBlockingStreamToText(
                    system = reduceSystem,
                    user = "Condense these section notes into crisp, factual bullet points while keeping [Page X] references:\n\n$groupBuf",
                    settings = settings.copy(temperature = 0.35f),
                    maxTokens = 260
                )
                if (condensed.error != null) {
                    emit(RagStreamUpdate("", representativeCitations, isFinished = true, error = condensed.error))
                    return@flow
                }
                folded.add(condensed.text.trim())
            }
            combined = folded
            round++
        }

        // REDUCE phase: stream final formatted summary to UI
        val finalSource = TokenEstimator.truncateToTokenBudget(combined.joinToString("\n\n"), windowBudget)
        val finalPrompt = buildFinalPrompt(mode, finalSource, windowLabel = "Full Document")
        streamFinalSummary(reduceSystem, finalPrompt, settings, representativeCitations).collect { emit(it) }
    }

    private fun streamFinalSummary(
        system: String,
        userPrompt: String,
        settings: InferenceSettings,
        citations: List<CitationSource>
    ): Flow<RagStreamUpdate> = flow {
        val acc = StringBuilder()
        var finalTps = 0f
        var err: String? = null
        llamaEngine.generateStream(
            messages = listOf(
                PromptMessage(MessageRole.SYSTEM, system),
                PromptMessage(MessageRole.USER, userPrompt)
            ),
            settings = settings.copy(temperature = minOf(settings.temperature, 0.55f)),
            maxNewTokens = settings.maxNewTokens.coerceAtLeast(512)
        ).collect { evt ->
            if (evt.token.isNotEmpty()) acc.append(evt.token)
            if (evt.tokensPerSecond > 0f) finalTps = evt.tokensPerSecond
            if (evt.error != null) err = evt.error
            emit(
                RagStreamUpdate(
                    accumulatedText = acc.toString(),
                    citations = citations,
                    isFinished = evt.isFinished,
                    tokensPerSecond = finalTps,
                    error = err
                )
            )
        }
    }

    private suspend fun runBlockingStreamToText(
        system: String,
        user: String,
        settings: InferenceSettings,
        maxTokens: Int
    ): CollectResult {
        val sb = StringBuilder()
        var error: String? = null
        llamaEngine.generateStream(
            messages = listOf(
                PromptMessage(MessageRole.SYSTEM, system),
                PromptMessage(MessageRole.USER, user)
            ),
            settings = settings,
            maxNewTokens = maxTokens
        ).collect { evt ->
            if (evt.token.isNotEmpty()) sb.append(evt.token)
            if (evt.error != null) error = evt.error
        }
        return CollectResult(sb.toString(), error)
    }

    private fun buildFinalPrompt(mode: SummaryMode, content: String, windowLabel: String): String {
        return when (mode) {
            SummaryMode.EXECUTIVE_TLDR -> """
                Write a clear **Executive TL;DR** for the following content ($windowLabel).
                Include:
                1. A 2–3 sentence headline overview.
                2. Core thesis or purpose.
                3. Most important conclusion or outcome.
                Preserve inline citations like [Page X] where relevant.

                Content:
                $content
            """.trimIndent()

            SummaryMode.CHAPTER_BREAKDOWN -> """
                Create a structured **Chapter / Section Breakdown** using Markdown headings for each major section ($windowLabel).
                For each section give a concise summary and cite its page range like [Page X].

                Content:
                $content
            """.trimIndent()

            SummaryMode.KEY_TAKEAWAYS -> """
                Extract the most valuable **Key Takeaways & Actionable Bullet Points** from the content below ($windowLabel).
                Group related points cleanly in Markdown bullets and keep inline [Page X] references.

                Content:
                $content
            """.trimIndent()
        }
    }

    private data class CollectResult(val text: String, val error: String?)

    private data class ChunkWindow(
        val label: String,
        val chunks: List<DocumentChunk>,
        val text: String
    )

    private fun groupIntoWindows(chunks: List<DocumentChunk>, maxTokensPerWindow: Int): List<ChunkWindow> {
        val windows = mutableListOf<ChunkWindow>()
        var currentChunks = mutableListOf<DocumentChunk>()
        val currentText = StringBuilder()
        var currentTokens = 0

        fun flush() {
            if (currentChunks.isEmpty()) return
            val first = currentChunks.first()
            val last = currentChunks.last()
            val label = if (first.pageNumber == last.pageNumber) {
                "Page ${first.pageNumber}"
            } else {
                "Pages ${first.pageNumber}–${last.pageNumber}"
            }
            windows.add(ChunkWindow(label, currentChunks, currentText.toString().trim()))
            currentChunks = mutableListOf()
            currentText.setLength(0)
            currentTokens = 0
        }

        for (c in chunks) {
            val formatted = "[Page ${c.pageNumber} | ${c.chapterTitle}]\n${c.content}\n\n"
            val tokens = TokenEstimator.estimateTokens(formatted)
            if (currentChunks.isNotEmpty() && currentTokens + tokens > maxTokensPerWindow) {
                flush()
            }
            currentChunks.add(c)
            currentText.append(formatted)
            currentTokens += tokens
        }
        flush()

        // Cap extreme multi-hundred-page books gracefully while staying evenly distributed
        return if (windows.size <= MAX_MAP_WINDOWS) {
            windows
        } else {
            val stride = windows.size.toDouble() / MAX_MAP_WINDOWS.toDouble()
            (0 until MAX_MAP_WINDOWS).map { idx -> windows[(idx * stride).toInt().coerceAtMost(windows.lastIndex)] }
        }
    }

    companion object {
        private const val MAX_MAP_WINDOWS = 16
    }
}
