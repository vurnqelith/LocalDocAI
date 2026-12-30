package com.localdoc.ai.domain.model

enum class ThemeMode(val label: String) {
    OLED_DARK("OLED Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

data class InferenceSettings(
    val contextWindow: Int = DEFAULT_CONTEXT_WINDOW,
    val temperature: Float = DEFAULT_TEMPERATURE,
    val topP: Float = DEFAULT_TOP_P,
    val repeatPenalty: Float = DEFAULT_REPEAT_PENALTY,
    val cpuThreads: Int = 4,
    val maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT
) {
    companion object {
        const val DEFAULT_CONTEXT_WINDOW = 2048
        const val MAX_CONTEXT_WINDOW = 4096
        const val MIN_CONTEXT_WINDOW = 512
        const val DEFAULT_TEMPERATURE = 0.7f
        const val DEFAULT_TOP_P = 0.9f
        const val DEFAULT_REPEAT_PENALTY = 1.1f
        const val DEFAULT_MAX_NEW_TOKENS = 512
        const val DEFAULT_SYSTEM_PROMPT =
            "You are LocalDoc AI, an offline document assistant. Answer clearly, accurately, and concisely using ONLY the provided document excerpts. " +
                "Always cite sources inline using [Page X] or [Chapter Y] matching the excerpt labels. " +
                "If the excerpts do not contain the answer, say so honestly instead of guessing."
        const val DEFAULT_GENERAL_SYSTEM_PROMPT =
            "You are LocalDoc AI, a friendly, helpful, and knowledgeable offline AI assistant running privately on the user's device. " +
                "Explain things clearly in plain, everyday language. Use Markdown formatting (headings, bullet points, tables, or fenced code blocks) when it improves readability. " +
                "Be honest if you are unsure about something."
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.OLED_DARK,
    val useDynamicColors: Boolean = true,
    val inference: InferenceSettings = InferenceSettings(),
    val autoClearKvOnLowRam: Boolean = true,
    val enableOcrFallback: Boolean = true,
    // Strictly OFF by default to preserve offline-first privacy.
    val enableOnlineTools: Boolean = false,
    val enableAgentTools: Boolean = true,
    val agentMaxSteps: Int = DEFAULT_AGENT_MAX_STEPS
) {
    companion object {
        const val DEFAULT_AGENT_MAX_STEPS = 3
        const val MIN_AGENT_MAX_STEPS = 1
        const val MAX_AGENT_MAX_STEPS = 5
    }
}
