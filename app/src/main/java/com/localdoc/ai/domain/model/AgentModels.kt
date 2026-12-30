package com.localdoc.ai.domain.model

data class AgentToolCall(
    val tool: String,
    val arguments: Map<String, String> = emptyMap()
) {
    fun primaryArg(vararg preferredKeys: String): String {
        for (key in preferredKeys) {
            arguments[key]?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        }
        return arguments.values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }
}

data class AgentToolResult(
    val tool: String,
    val summary: String,
    val output: String,
    val success: Boolean,
    val isOnline: Boolean = false
)

enum class AgentToolName(
    val wireName: String,
    val requiresOnline: Boolean,
    val description: String,
    val exampleJson: String
) {
    CALCULATE(
        wireName = "calculate",
        requiresOnline = false,
        description = "Evaluate math expressions accurately (e.g. (125 * 1.18) + 45, sqrt(144)).",
        exampleJson = """{"tool":"calculate","args":{"expression":"125 * 1.18"}}"""
    ),
    GET_DATETIME(
        wireName = "get_datetime",
        requiresOnline = false,
        description = "Get the device's current local date, day of week, and time.",
        exampleJson = """{"tool":"get_datetime","args":{}}"""
    ),
    LIST_DOCUMENTS(
        wireName = "list_documents",
        requiresOnline = false,
        description = "List documents currently imported into the user's LocalDoc library.",
        exampleJson = """{"tool":"list_documents","args":{}}"""
    ),
    SEARCH_DOCUMENTS(
        wireName = "search_documents",
        requiresOnline = false,
        description = "Search imported library documents by topic or question.",
        exampleJson = """{"tool":"search_documents","args":{"query":"invoice total"}}"""
    ),
    WEB_SEARCH(
        wireName = "web_search",
        requiresOnline = true,
        description = "Search the live web using free DuckDuckGo / Wikipedia search (no API key).",
        exampleJson = """{"tool":"web_search","args":{"query":"latest Android version"}}"""
    ),
    FETCH_WEBPAGE(
        wireName = "fetch_webpage",
        requiresOnline = true,
        description = "Read clean text from a public http/https webpage URL.",
        exampleJson = """{"tool":"fetch_webpage","args":{"url":"https://example.com"}}"""
    );

    companion object {
        fun fromWireName(raw: String): AgentToolName? {
            val normalized = raw.trim().lowercase().replace('-', '_')
            return entries.firstOrNull { it.wireName == normalized }
        }

        fun available(enableAgentTools: Boolean, enableOnlineTools: Boolean): List<AgentToolName> {
            if (!enableAgentTools) return emptyList()
            return entries.filter { !it.requiresOnline || enableOnlineTools }
        }
    }
}
