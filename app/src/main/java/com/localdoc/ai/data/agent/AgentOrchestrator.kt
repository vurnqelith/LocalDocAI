package com.localdoc.ai.data.agent

import com.localdoc.ai.core.util.TokenEstimator
import com.localdoc.ai.data.embedding.OnnxEmbeddingEngine
import com.localdoc.ai.data.embedding.VectorSearchEngine
import com.localdoc.ai.data.llm.LlamaEngine
import com.localdoc.ai.data.llm.PromptMessage
import com.localdoc.ai.domain.model.AgentToolCall
import com.localdoc.ai.domain.model.AgentToolName
import com.localdoc.ai.domain.model.AgentToolResult
import com.localdoc.ai.domain.model.AppSettings
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.InferenceSettings
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.usecase.RagQueryUseCase
import com.localdoc.ai.domain.usecase.RagStreamUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bounded multi-step tool-calling orchestrator for General Chat.
 *
 * When `enableAgentTools == false`, behaves identically to plain offline General Chat.
 * Online tools (`web_search`, `fetch_webpage`) are completely hidden from the prompt AND
 * hard-blocked at execution time unless `enableOnlineTools == true`.
 */
@Singleton
class AgentOrchestrator @Inject constructor(
    private val llamaEngine: LlamaEngine,
    private val webToolsClient: WebToolsClient,
    private val documentRepository: DocumentRepository,
    private val embeddingEngine: OnnxEmbeddingEngine,
    private val vectorSearchEngine: VectorSearchEngine
) {

    fun runGeneralWithTools(
        question: String,
        recentHistory: List<ChatMessage>,
        appSettings: AppSettings
    ): Flow<RagStreamUpdate> = flow {
        val inference = appSettings.inference
        val availableTools = AgentToolName.available(
            enableAgentTools = appSettings.enableAgentTools,
            enableOnlineTools = appSettings.enableOnlineTools
        )

        if (availableTools.isEmpty()) {
            streamPlainGeneral(question, recentHistory, inference).collect { emit(it) }
            return@flow
        }

        val allowedSet = availableTools.toSet()
        val maxSteps = appSettings.agentMaxSteps.coerceIn(
            AppSettings.MIN_AGENT_MAX_STEPS,
            AppSettings.MAX_AGENT_MAX_STEPS
        )
        val systemPrompt = buildAgentSystemPrompt(availableTools, appSettings.enableOnlineTools)
        val observations = mutableListOf<AgentToolResult>()
        val statusLog = StringBuilder()

        // Fast-path deterministic shortcut for pure math or explicit URL questions so even 0.5B models shine
        detectFastPathTool(question, allowedSet)?.let { fastCall ->
            emitStatus(statusLog, describeCall(fastCall), emitFn = { text ->
                emit(RagStreamUpdate(accumulatedText = text, citations = emptyList(), isFinished = false))
            })
            val result = executeTool(fastCall, appSettings.enableOnlineTools)
            observations.add(result)
            appendResultBadge(statusLog, result)
            emit(RagStreamUpdate(accumulatedText = statusLog.toString(), citations = emptyList(), isFinished = false))
        }

        var step = observations.size
        while (step < maxSteps) {
            val planningPrompt = buildAgentMessages(
                question = question,
                recentHistory = recentHistory,
                systemPrompt = systemPrompt,
                observations = observations,
                inference = inference
            )

            // Run decision pass (buffered so raw <tool> JSON never flashes in chat unless it's a direct answer)
            val decisionBuffer = StringBuilder()
            var decisionError: String? = null
            var decisionTps = 0f

            llamaEngine.generateStream(
                messages = planningPrompt,
                settings = inference.copy(temperature = inference.temperature.coerceAtMost(0.4f)),
                maxNewTokens = if (step == maxSteps - 1) inference.maxNewTokens else DECISION_MAX_TOKENS
            ).collect { evt ->
                if (evt.token.isNotEmpty()) decisionBuffer.append(evt.token)
                if (evt.tokensPerSecond > 0f) decisionTps = evt.tokensPerSecond
                if (evt.error != null) decisionError = evt.error
            }

            if (decisionError != null) {
                emit(
                    RagStreamUpdate(
                        accumulatedText = statusLog.toString(),
                        citations = emptyList(),
                        isFinished = true,
                        tokensPerSecond = decisionTps,
                        error = decisionError
                    )
                )
                return@flow
            }

            val rawDecision = decisionBuffer.toString()
            val toolCall = if (step < maxSteps - 1) {
                AgentToolParser.parse(rawDecision, allowedSet)
            } else {
                null
            }

            if (toolCall == null) {
                val cleanedAnswer = AgentToolParser.stripToolMarkup(rawDecision).ifBlank { rawDecision.trim() }
                val finalOutput = buildString {
                    if (statusLog.isNotEmpty()) {
                        append(statusLog.toString().trimEnd())
                        append("\n\n")
                    }
                    append(cleanedAnswer)
                }
                emit(
                    RagStreamUpdate(
                        accumulatedText = finalOutput,
                        citations = emptyList(),
                        isFinished = true,
                        tokensPerSecond = decisionTps
                    )
                )
                return@flow
            }

            // Execute requested tool safely
            emitStatus(statusLog, describeCall(toolCall), emitFn = { text ->
                emit(RagStreamUpdate(accumulatedText = text, citations = emptyList(), isFinished = false))
            })
            val result = executeTool(toolCall, appSettings.enableOnlineTools)
            observations.add(result)
            appendResultBadge(statusLog, result)
            emit(RagStreamUpdate(accumulatedText = statusLog.toString(), citations = emptyList(), isFinished = false))
            step++
        }

        // Final streaming synthesis turn after tool observations
        val finalMessages = buildFinalSynthesisMessages(
            question = question,
            recentHistory = recentHistory,
            observations = observations,
            inference = inference,
            onlineEnabled = appSettings.enableOnlineTools
        )
        val prefix = if (statusLog.isNotEmpty()) statusLog.toString().trimEnd() + "\n\n" else ""
        val acc = StringBuilder(prefix)
        var finalTps = 0f
        var streamError: String? = null

        llamaEngine.generateStream(finalMessages, inference, inference.maxNewTokens).collect { evt ->
            if (evt.token.isNotEmpty()) acc.append(evt.token)
            if (evt.tokensPerSecond > 0f) finalTps = evt.tokensPerSecond
            if (evt.error != null) streamError = evt.error
            emit(
                RagStreamUpdate(
                    accumulatedText = acc.toString(),
                    citations = emptyList(),
                    isFinished = evt.isFinished,
                    tokensPerSecond = finalTps,
                    error = streamError
                )
            )
        }
    }

    private fun streamPlainGeneral(
        question: String,
        recentHistory: List<ChatMessage>,
        settings: InferenceSettings
    ): Flow<RagStreamUpdate> = flow {
        val promptMessages = RagQueryUseCase.buildGeneralPromptMessages(
            question = question,
            recentHistory = recentHistory,
            settings = settings
        )
        val acc = StringBuilder()
        var finalTps = 0f
        var streamError: String? = null

        llamaEngine.generateStream(promptMessages, settings, settings.maxNewTokens).collect { evt ->
            if (evt.token.isNotEmpty()) acc.append(evt.token)
            if (evt.tokensPerSecond > 0f) finalTps = evt.tokensPerSecond
            if (evt.error != null) streamError = evt.error
            emit(
                RagStreamUpdate(
                    accumulatedText = acc.toString(),
                    citations = emptyList(),
                    isFinished = evt.isFinished,
                    tokensPerSecond = finalTps,
                    error = streamError
                )
            )
        }
    }

    private suspend fun executeTool(call: AgentToolCall, onlineAllowed: Boolean): AgentToolResult {
        return when (AgentToolName.fromWireName(call.tool)) {
            AgentToolName.CALCULATE -> {
                val expr = call.primaryArg("expression", "expr", "math", "query")
                SafeMathEvaluator.evaluate(expr).fold(
                    onSuccess = { num ->
                        val formatted = SafeMathEvaluator.formatResult(num)
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Calculated `$expr` = **$formatted**",
                            output = "$expr = $formatted",
                            success = true
                        )
                    },
                    onFailure = { err ->
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Math error: ${err.message}",
                            output = "Error evaluating '$expr': ${err.message}",
                            success = false
                        )
                    }
                )
            }

            AgentToolName.GET_DATETIME -> {
                val now = LocalDateTime.now()
                val zone = ZoneId.systemDefault().id
                val formatted = now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm", Locale.getDefault()))
                AgentToolResult(
                    tool = call.tool,
                    summary = "Checked local time: $formatted ($zone)",
                    output = "Current local date & time: $formatted ($zone)",
                    success = true
                )
            }

            AgentToolName.LIST_DOCUMENTS -> {
                val docs = documentRepository.observeDocuments().first()
                if (docs.isEmpty()) {
                    AgentToolResult(
                        tool = call.tool,
                        summary = "Library is empty (0 documents)",
                        output = "No documents are imported in the user's library yet.",
                        success = true
                    )
                } else {
                    val text = docs.take(25).joinToString("\n") { d ->
                        "- ${d.title} (${d.format.name}, ${d.pageCount} pages, ${d.chunkCount} chunks)"
                    }
                    AgentToolResult(
                        tool = call.tool,
                        summary = "Listed ${docs.size} library document(s)",
                        output = text,
                        success = true
                    )
                }
            }

            AgentToolName.SEARCH_DOCUMENTS -> {
                val query = call.primaryArg("query", "q", "topic", "text")
                val docs = documentRepository.observeDocuments().first()
                if (docs.isEmpty()) {
                    AgentToolResult(
                        tool = call.tool,
                        summary = "No documents to search",
                        output = "The library has no imported documents yet.",
                        success = false
                    )
                } else {
                    val docIds = docs.map { it.id }
                    val chunks = documentRepository.getChunksForDocuments(docIds)
                    if (chunks.isEmpty()) {
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Documents not indexed yet",
                            output = "Imported documents have no indexed chunks yet.",
                            success = false
                        )
                    } else {
                        val qEmb = embeddingEngine.embed(query)
                        val hits = vectorSearchEngine.searchTopK(qEmb, chunks, topK = 3)
                        val formatted = hits.joinToString("\n\n") { h ->
                            val c = h.chunk
                            "[${c.documentTitle} | Page ${c.pageNumber}] ${c.content.take(420)}"
                        }
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Found ${hits.size} matching snippet(s) for \"$query\"",
                            output = formatted.ifBlank { "No matching passages found." },
                            success = true
                        )
                    }
                }
            }

            AgentToolName.WEB_SEARCH -> {
                val query = call.primaryArg("query", "q", "search")
                webToolsClient.webSearch(query, onlineAllowed = onlineAllowed, maxResults = 5).fold(
                    onSuccess = { hits ->
                        if (hits.isEmpty()) {
                            AgentToolResult(
                                tool = call.tool,
                                summary = "No web results for \"$query\"",
                                output = "Web search returned no results for '$query'.",
                                success = false,
                                isOnline = true
                            )
                        } else {
                            val text = hits.mapIndexed { idx, r ->
                                "${idx + 1}. ${r.title}\n   URL: ${r.url}\n   ${r.snippet}"
                            }.joinToString("\n\n")
                            AgentToolResult(
                                tool = call.tool,
                                summary = "Web search found ${hits.size} result(s) for \"$query\"",
                                output = text,
                                success = true,
                                isOnline = true
                            )
                        }
                    },
                    onFailure = { err ->
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Web search failed: ${err.message}",
                            output = "Web search error: ${err.message}",
                            success = false,
                            isOnline = true
                        )
                    }
                )
            }

            AgentToolName.FETCH_WEBPAGE -> {
                val url = call.primaryArg("url", "link", "href")
                webToolsClient.fetchWebpage(url, onlineAllowed = onlineAllowed, maxChars = 1800).fold(
                    onSuccess = { pageText ->
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Read webpage: $url",
                            output = pageText,
                            success = true,
                            isOnline = true
                        )
                    },
                    onFailure = { err ->
                        AgentToolResult(
                            tool = call.tool,
                            summary = "Failed to read URL: ${err.message}",
                            output = "Webpage error: ${err.message}",
                            success = false,
                            isOnline = true
                        )
                    }
                )
            }

            null -> AgentToolResult(
                tool = call.tool,
                summary = "Unknown tool '${call.tool}'",
                output = "Tool '${call.tool}' is not available.",
                success = false
            )
        }
    }

    private fun buildAgentMessages(
        question: String,
        recentHistory: List<ChatMessage>,
        systemPrompt: String,
        observations: List<AgentToolResult>,
        inference: InferenceSettings
    ): List<PromptMessage> {
        val base = RagQueryUseCase.buildGeneralPromptMessages(
            question = question,
            recentHistory = recentHistory,
            settings = inference,
            systemPrompt = systemPrompt
        ).toMutableList()

        if (observations.isNotEmpty()) {
            val budget = (inference.contextWindow / 3).coerceIn(250, 900)
            val obsText = TokenEstimator.truncateToTokenBudget(
                observations.joinToString("\n\n") { res ->
                    "Tool result (${res.tool}):\n${res.output}"
                },
                budget
            )
            base.add(
                PromptMessage(
                    MessageRole.USER,
                    "Tool results:\n$obsText\n\nNow answer the user's question clearly using these results, or call another tool if strictly necessary."
                )
            )
        }
        return base
    }

    private fun buildFinalSynthesisMessages(
        question: String,
        recentHistory: List<ChatMessage>,
        observations: List<AgentToolResult>,
        inference: InferenceSettings,
        onlineEnabled: Boolean
    ): List<PromptMessage> {
        val modeNote = if (onlineEnabled) "with optional online web tools" else "running 100% offline"
        val synthSystem = "You are LocalDoc AI ($modeNote). Use the provided tool results to give a clear, accurate, concise answer in plain language. Include URLs when citing web results. Never invent facts."
        val base = RagQueryUseCase.buildGeneralPromptMessages(
            question = question,
            recentHistory = recentHistory,
            settings = inference,
            systemPrompt = synthSystem
        ).toMutableList()

        val budget = (inference.contextWindow / 2).coerceIn(300, 1100)
        val obsText = TokenEstimator.truncateToTokenBudget(
            observations.joinToString("\n\n") { res ->
                "Tool result (${res.tool}):\n${res.output}"
            },
            budget
        )
        base.add(
            PromptMessage(
                MessageRole.USER,
                "Tool results:\n$obsText\n\nAnswer this question directly: $question"
            )
        )
        return base
    }

    private suspend fun emitStatus(
        statusLog: StringBuilder,
        line: String,
        emitFn: suspend (String) -> Unit
    ) {
        val preview = buildString {
            append(statusLog)
            append("> *").append(line).append("…*\n")
        }
        emitFn(preview)
    }

    private fun appendResultBadge(statusLog: StringBuilder, result: AgentToolResult) {
        val icon = when {
            !result.success -> "⚠️"
            result.isOnline -> "🌐"
            result.tool == AgentToolName.CALCULATE.wireName -> "🧮"
            result.tool == AgentToolName.GET_DATETIME.wireName -> "🕒"
            else -> "📚"
        }
        statusLog.append("> $icon ").append(result.summary).append("\n")
    }

    private fun describeCall(call: AgentToolCall): String = when (AgentToolName.fromWireName(call.tool)) {
        AgentToolName.WEB_SEARCH -> "Searching the web for \"${call.primaryArg("query", "q")}\""
        AgentToolName.FETCH_WEBPAGE -> "Reading ${call.primaryArg("url", "link")}"
        AgentToolName.CALCULATE -> "Calculating ${call.primaryArg("expression", "expr")}"
        AgentToolName.GET_DATETIME -> "Checking current date & time"
        AgentToolName.LIST_DOCUMENTS -> "Listing library documents"
        AgentToolName.SEARCH_DOCUMENTS -> "Searching library for \"${call.primaryArg("query", "q")}\""
        null -> "Running ${call.tool}"
    }

    companion object {
        private const val DECISION_MAX_TOKENS = 220

        private val pureMathRegex = Regex("""^\s*(?:calculate|compute|what\s+is|eval(?:uate)?)?\s*([0-9+\-*/%^().\s×÷−]+)\s*\??\s*$""", RegexOption.IGNORE_CASE)
        private val urlRegex = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

        fun buildAgentSystemPrompt(
            availableTools: List<AgentToolName>,
            onlineEnabled: Boolean
        ): String = buildString {
            val modeLabel = if (onlineEnabled) "with optional online web tools enabled" else "100% offline"
            appendLine("You are LocalDoc AI, a helpful assistant ($modeLabel).")
            appendLine("You can answer directly OR call ONE tool when needed by outputting ONLY:")
            appendLine("<tool>{\"tool\":\"TOOL_NAME\",\"args\":{...}}</tool>")
            appendLine("Available tools:")
            availableTools.forEach { t ->
                appendLine("- ${t.wireName}: ${t.description} Example: <tool>${t.exampleJson}</tool>")
            }
            appendLine("If you do not need a tool, answer normally in plain Markdown without any <tool> tag.")
        }

        /**
         * Lightweight deterministic shortcut so even small 0.5B models immediately get
         * exact answers for simple math, date/time, or pasted URLs without burning a planning step.
         */
        fun detectFastPathTool(question: String, allowedTools: Set<AgentToolName>): AgentToolCall? {
            val trimmed = question.trim()
            if (AgentToolName.FETCH_WEBPAGE in allowedTools) {
                urlRegex.find(trimmed)?.value?.let { foundUrl ->
                    if (trimmed.contains("read", true) ||
                        trimmed.contains("summari", true) ||
                        trimmed.contains("open", true) ||
                        trimmed.contains("check", true) ||
                        trimmed.contains("what does", true) ||
                        trimmed == foundUrl
                    ) {
                        return AgentToolCall(AgentToolName.FETCH_WEBPAGE.wireName, mapOf("url" to foundUrl))
                    }
                }
            }
            if (AgentToolName.GET_DATETIME in allowedTools) {
                val lower = trimmed.lowercase(Locale.US)
                if (lower.contains("what time is it") ||
                    lower.contains("current time") ||
                    lower.contains("today's date") ||
                    lower.contains("what date is today") ||
                    lower.contains("what day is it")
                ) {
                    return AgentToolCall(AgentToolName.GET_DATETIME.wireName)
                }
            }
            if (AgentToolName.CALCULATE in allowedTools) {
                val match = pureMathRegex.matchEntire(trimmed)
                val expr = match?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (expr.any { it in "+-*/%^×÷−" } && expr.any { it.isDigit() }) {
                    return AgentToolCall(AgentToolName.CALCULATE.wireName, mapOf("expression" to expr))
                }
            }
            return null
        }
    }
}
