package com.localdoc.ai.domain.model

enum class RamPressureLevel {
    NORMAL,
    MODERATE,
    CRITICAL
}

data class RamSnapshot(
    val totalBytes: Long = 0L,
    val availableBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val lowMemory: Boolean = false,
    val thresholdBytes: Long = 0L,
    val pressureLevel: RamPressureLevel = RamPressureLevel.NORMAL
) {
    val usedFraction: Float
        get() = if (totalBytes > 0L) (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class LocalModel(
    val id: Long = 0,
    val displayName: String,
    val fileName: String,
    val sourceUriString: String,
    val localFilePath: String,
    val fileSizeBytes: Long,
    val architecture: String,
    val quantization: String,
    val parameterCount: Long,
    val trainingContextLength: Int,
    val chatTemplatePreview: String,
    val isActive: Boolean,
    val addedAt: Long
) {
    val exceeds6GbRamSafeThreshold: Boolean
        get() = fileSizeBytes > SAFE_MODEL_SIZE_BYTES

    companion object {
        // 2.8 GB threshold ensures OS + JVM + KV cache + ONNX stay well inside 6 GB RAM
        const val SAFE_MODEL_SIZE_BYTES: Long = (2.8 * 1024.0 * 1024.0 * 1024.0).toLong()
    }
}

enum class MessageRole(val wireName: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant")
}

enum class ChatMode {
    GENERAL,
    DOCUMENT_RAG
}

data class ChatSession(
    val id: Long = 0,
    val title: String,
    val documentIds: List<Long>,
    val documentTitlesSummary: String,
    val createdAt: Long,
    val updatedAt: Long
) {
    val isGeneralChat: Boolean
        get() = documentIds.isEmpty()
}

data class ChatMessage(
    val id: Long = 0,
    val sessionId: Long,
    val role: MessageRole,
    val content: String,
    val citations: List<CitationSource> = emptyList(),
    val isStreaming: Boolean = false,
    val tokensPerSecond: Float = 0f,
    val createdAt: Long = System.currentTimeMillis()
)

enum class SummaryMode(val label: String, val shortLabel: String) {
    EXECUTIVE_TLDR("Executive TL;DR", "TL;DR"),
    CHAPTER_BREAKDOWN("Chapter / Section Breakdown", "Chapters"),
    KEY_TAKEAWAYS("Key Takeaways & Bullet Points", "Takeaways")
}

data class LlmEngineStatus(
    val nativeLibraryLoaded: Boolean = false,
    val isModelLoaded: Boolean = false,
    val isLoading: Boolean = false,
    val isGenerating: Boolean = false,
    val activeModelId: Long? = null,
    val activeModelName: String? = null,
    val detectedTemplateName: String? = null,
    val effectiveContextWindow: Int? = null,
    val memoryNotice: String? = null,
    val lastError: String? = null
)

data class EmbeddingEngineStatus(
    val isOnnxReady: Boolean = false,
    val modelName: String = "Lexical Hash Fallback (384-d)",
    val vocabSize: Int = 0,
    val dimension: Int = 384,
    val modelFilePath: String? = null,
    val vocabFilePath: String? = null
)
