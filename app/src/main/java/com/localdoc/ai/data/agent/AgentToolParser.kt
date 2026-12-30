package com.localdoc.ai.data.agent

import com.localdoc.ai.domain.model.AgentToolCall
import com.localdoc.ai.domain.model.AgentToolName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Forgiving parser for tool calls emitted by small on-device models (0.5B–4B+).
 * Recognizes:
 *  1) <tool>{"tool":"web_search","args":{"query":"..."}}</tool>
 *  2) ```tool / ```json fenced blocks with {"tool": ..., "args": ...}
 *  3) Inline bare JSON object containing a valid "tool" key
 */
object AgentToolParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val xmlToolRegex = Regex("""<tool>\s*(\{[\s\S]*?\})\s*</tool>""", RegexOption.IGNORE_CASE)
    private val fencedRegex = Regex("""```(?:tool|json)?\s*(\{[\s\S]*?\})\s*```""", RegexOption.IGNORE_CASE)
    private val bareJsonRegex = Regex("""\{\s*"(?:tool|name)"\s*:[\s\S]*?\}""")

    fun parse(
        modelOutput: String,
        allowedTools: Set<AgentToolName>
    ): AgentToolCall? {
        if (allowedTools.isEmpty() || modelOutput.isBlank()) return null

        val candidates = sequence {
            xmlToolRegex.findAll(modelOutput).forEach { yield(it.groupValues[1]) }
            fencedRegex.findAll(modelOutput).forEach { yield(it.groupValues[1]) }
            bareJsonRegex.findAll(modelOutput).forEach { yield(it.value) }
        }

        for (raw in candidates) {
            val call = parseJsonObject(raw, allowedTools)
            if (call != null) return call
        }
        return null
    }

    private fun parseJsonObject(raw: String, allowedTools: Set<AgentToolName>): AgentToolCall? {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val toolNameRaw = (obj["tool"] as? JsonPrimitive)?.contentOrNull
            ?: (obj["name"] as? JsonPrimitive)?.contentOrNull
            ?: return null

        val enumTool = AgentToolName.fromWireName(toolNameRaw) ?: return null
        if (enumTool !in allowedTools) return null

        val argsElement = obj["args"] ?: obj["arguments"] ?: obj["parameters"]
        val argsMap = buildMap<String, String> {
            when (argsElement) {
                is JsonObject -> {
                    for ((k, v) in argsElement) {
                        val content = (v as? JsonPrimitive)?.contentOrNull ?: v.toString().trim('"')
                        put(k, content)
                    }
                }
                else -> {
                    // Fallback: grab flat top-level keys other than tool/name
                    for ((k, v) in obj) {
                        if (k == "tool" || k == "name") continue
                        val content = (v as? JsonPrimitive)?.contentOrNull ?: continue
                        put(k, content)
                    }
                }
            }
        }
        return AgentToolCall(tool = enumTool.wireName, arguments = argsMap)
    }

    fun stripToolMarkup(text: String): String {
        return text
            .replace(xmlToolRegex, "")
            .replace(fencedRegex) { match ->
                if (match.groupValues[1].contains("\"tool\"")) "" else match.value
            }
            .trim()
    }
}
