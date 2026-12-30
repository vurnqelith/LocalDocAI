package com.localdoc.ai

import com.localdoc.ai.data.agent.AgentOrchestrator
import com.localdoc.ai.data.agent.AgentToolParser
import com.localdoc.ai.data.agent.SafeMathEvaluator
import com.localdoc.ai.data.agent.WebToolsClient
import com.localdoc.ai.data.organizer.FileOrganizerPlanner
import com.localdoc.ai.data.organizer.OrganizerFileItem
import com.localdoc.ai.domain.model.AgentToolName
import com.localdoc.ai.domain.model.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAndOrganizerUnitTest {

    // --- Settings defaults & privacy guarantees ---

    @Test
    fun `default AppSettings keeps online tools strictly OFF`() {
        val defaults = AppSettings()
        assertFalse("Online tools MUST default to OFF", defaults.enableOnlineTools)
        assertTrue(defaults.enableAgentTools)
        assertEquals(3, defaults.agentMaxSteps)
    }

    @Test
    fun `available tools strictly exclude online tools when offline`() {
        val disabled = AgentToolName.available(enableAgentTools = false, enableOnlineTools = true)
        assertTrue(disabled.isEmpty())

        val offline = AgentToolName.available(enableAgentTools = true, enableOnlineTools = false)
        assertTrue(offline.contains(AgentToolName.CALCULATE))
        assertTrue(offline.contains(AgentToolName.GET_DATETIME))
        assertTrue(offline.contains(AgentToolName.LIST_DOCUMENTS))
        assertTrue(offline.contains(AgentToolName.SEARCH_DOCUMENTS))
        assertFalse(offline.contains(AgentToolName.WEB_SEARCH))
        assertFalse(offline.contains(AgentToolName.FETCH_WEBPAGE))

        val online = AgentToolName.available(enableAgentTools = true, enableOnlineTools = true)
        assertEquals(AgentToolName.entries.size, online.size)
    }

    // --- SafeMathEvaluator ---

    @Test
    fun `math evaluator handles precedence, functions, unicode, and formatting`() {
        assertEquals("14", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("2 + 3 * 4").getOrThrow()))
        assertEquals("20", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("(2 + 3) * 4").getOrThrow()))
        assertEquals("147.5", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("125 × 1.18").getOrThrow()))
        assertEquals("12", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("sqrt(144)").getOrThrow()))
        assertEquals("8", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("2^3").getOrThrow()))
        assertEquals("500", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("1,000 ÷ 2").getOrThrow()))
        assertEquals("2", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("log10(100)").getOrThrow()))
        assertEquals("5", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("abs(-5)").getOrThrow()))
        assertEquals("1", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("10 % 3").getOrThrow()))
        assertEquals("0.15", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("15%").getOrThrow()))
        assertEquals("30", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("200 * 15%").getOrThrow()))
        assertEquals("1.15", SafeMathEvaluator.formatResult(SafeMathEvaluator.evaluate("15% + 1").getOrThrow()))
        assertEquals(Math.PI, SafeMathEvaluator.evaluate("pi").getOrThrow(), 1e-9)
    }

    @Test
    fun `math evaluator safely rejects invalid and dangerous expressions`() {
        assertTrue(SafeMathEvaluator.evaluate("").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("10 / 0").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("10 % 0").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("sqrt(-9)").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("ln(0)").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("2 + * 3").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("unknown(5)").isFailure)
        assertTrue(SafeMathEvaluator.evaluate("(2 + 3").isFailure)
    }

    // --- AgentToolParser ---

    @Test
    fun `tool parser recognizes XML tags, fenced blocks, bare JSON, and aliases`() {
        val all = AgentToolName.entries.toSet()

        val xmlCall = AgentToolParser.parse(
            """<tool>{"tool":"web_search","args":{"query":"Kotlin 2.0"}}</tool>""",
            all
        )
        assertNotNull(xmlCall)
        assertEquals("web_search", xmlCall?.tool)
        assertEquals("Kotlin 2.0", xmlCall?.primaryArg("query"))

        val fencedCall = AgentToolParser.parse(
            "```tool\n{\"name\":\"calculate\",\"arguments\":{\"expression\":\"42*2\"}}\n```",
            all
        )
        assertEquals("calculate", fencedCall?.tool)
        assertEquals("42*2", fencedCall?.primaryArg("expression"))

        val flatCall = AgentToolParser.parse(
            """Sure! {"tool":"search_documents","query":"lease terms"}""",
            all
        )
        assertEquals("search_documents", flatCall?.tool)
        assertEquals("lease terms", flatCall?.primaryArg("query"))
    }

    @Test
    fun `tool parser strictly enforces allowed toolset and rejects unknown tools`() {
        val offlineOnly = AgentToolName.available(enableAgentTools = true, enableOnlineTools = false).toSet()

        assertNull(
            AgentToolParser.parse(
                """<tool>{"tool":"web_search","args":{"query":"news"}}</tool>""",
                offlineOnly
            )
        )
        assertNull(
            AgentToolParser.parse(
                """<tool>{"tool":"delete_all_files","args":{}}</tool>""",
                AgentToolName.entries.toSet()
            )
        )
        assertNull(AgentToolParser.parse("just normal text with {braces}", AgentToolName.entries.toSet()))
    }

    @Test
    fun `stripToolMarkup removes tool blocks while keeping normal code blocks`() {
        val mixed = """
            <tool>{"tool":"calculate","args":{"expression":"2+2"}}</tool>
            ```kotlin
            val x = 4
            ```
            Done!
        """.trimIndent()
        val stripped = AgentToolParser.stripToolMarkup(mixed)
        assertFalse(stripped.contains("<tool>"))
        assertTrue(stripped.contains("val x = 4"))
        assertTrue(stripped.contains("Done!"))
    }

    // --- AgentOrchestrator fast-path & prompt safety ---

    @Test
    fun `fast path detects math, datetime, and URLs respecting online gate`() {
        val offline = AgentToolName.available(enableAgentTools = true, enableOnlineTools = false).toSet()
        val online = AgentToolName.available(enableAgentTools = true, enableOnlineTools = true).toSet()

        assertEquals("calculate", AgentOrchestrator.detectFastPathTool("what is 125 * 1.18?", offline)?.tool)
        assertEquals("get_datetime", AgentOrchestrator.detectFastPathTool("What is today's date?", offline)?.tool)
        assertNull(AgentOrchestrator.detectFastPathTool("Summarize https://example.com", offline))
        assertEquals("fetch_webpage", AgentOrchestrator.detectFastPathTool("Summarize https://example.com", online)?.tool)
        assertNull(AgentOrchestrator.detectFastPathTool("Explain photosynthesis simply", online))
    }

    @Test
    fun `agent system prompt hides online tools when offline`() {
        val offlinePrompt = AgentOrchestrator.buildAgentSystemPrompt(
            AgentToolName.available(enableAgentTools = true, enableOnlineTools = false),
            onlineEnabled = false
        )
        assertFalse(offlinePrompt.contains("web_search"))
        assertFalse(offlinePrompt.contains("fetch_webpage"))
        assertTrue(offlinePrompt.contains("100% offline"))
    }

    // --- WebToolsClient security & URL parsing ---

    @Test
    fun `web client blocks non-http schemes and private SSRF addresses`() {
        val blocked = listOf(
            "file:///etc/passwd",
            "ftp://example.com/file",
            "javascript:alert(1)",
            "http://localhost:8080/admin",
            "http://127.0.0.1/secret",
            "http://10.0.0.1/router",
            "http://192.168.1.1/",
            "http://172.16.0.5/",
            "http://169.254.169.254/latest/meta-data/"
        )
        for (url in blocked) {
            val result = runCatching { WebToolsClient.validatePublicHttpUrl(url) }
            assertTrue("Expected SSRF block for $url", result.isFailure)
        }
        assertEquals("https://example.com/page", WebToolsClient.validatePublicHttpUrl("https://example.com/page").toString())
    }

    @Test
    fun `duckduckgo redirect URL unwrapper extracts target URL`() {
        val raw = "//duckduckgo.com/l/?uddg=https%3A%2F%2Fen.wikipedia.org%2Fwiki%2FKotlin&rut=abc"
        assertEquals("https://en.wikipedia.org/wiki/Kotlin", WebToolsClient.unwrapDuckDuckGoUrl(raw))
    }

    @Test
    fun `web client refuses network access when onlineAllowed is false`() = kotlinx.coroutines.test.runTest {
        val client = WebToolsClient()
        assertTrue(client.webSearch("android", onlineAllowed = false).isFailure)
        assertTrue(client.fetchWebpage("https://example.com", onlineAllowed = false).isFailure)
    }

    // --- FileOrganizerPlanner ---

    @Test
    fun `organizer categorizes files accurately, skips hidden files, and supports flat mode`() {
        val items = listOf(
            OrganizerFileItem("1", "invoice_oct_2026.pdf", "application/pdf", 100),
            OrganizerFileItem("2", "my_resume.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 200),
            OrganizerFileItem("3", "book.epub", "application/epub+zip", 300),
            OrganizerFileItem("4", "budget.xlsx", "application/octet-stream", 400),
            OrganizerFileItem("5", "vacation.jpg", "image/jpeg", 500),
            OrganizerFileItem("6", "clip.mp4", "video/mp4", 600),
            OrganizerFileItem("7", "song.mp3", "audio/mpeg", 700),
            OrganizerFileItem("8", "backup.zip", "application/zip", 800),
            OrganizerFileItem("9", "app-debug.apk", "application/vnd.android.package-archive", 900),
            OrganizerFileItem("10", "Qwen2.5.gguf", "application/octet-stream", 1000),
            OrganizerFileItem("11", ".nomedia", "application/octet-stream", 0)
        )

        val nested = FileOrganizerPlanner.buildPlan(items, smartKeywords = true, flatFolders = false)
            .associateBy { it.item.name }
        assertNull("Hidden files must be skipped", nested[".nomedia"])
        assertEquals("Documents/Finance & Receipts", nested["invoice_oct_2026.pdf"]?.targetFolder)
        assertEquals("Documents/Study & Work", nested["my_resume.docx"]?.targetFolder)
        assertEquals("Documents/E-Books", nested["book.epub"]?.targetFolder)
        assertEquals("Documents/Spreadsheets", nested["budget.xlsx"]?.targetFolder)
        assertEquals("Media/Images", nested["vacation.jpg"]?.targetFolder)
        assertEquals("Media/Videos", nested["clip.mp4"]?.targetFolder)
        assertEquals("Media/Audio", nested["song.mp3"]?.targetFolder)
        assertEquals("Archives", nested["backup.zip"]?.targetFolder)
        assertEquals("Apps (APKs)", nested["app-debug.apk"]?.targetFolder)
        assertEquals("Code & Models", nested["Qwen2.5.gguf"]?.targetFolder)

        val flatNoKeywords = FileOrganizerPlanner.buildPlan(items, smartKeywords = false, flatFolders = true)
            .associateBy { it.item.name }
        assertEquals("PDFs", flatNoKeywords["invoice_oct_2026.pdf"]?.targetFolder)
        assertEquals("Images", flatNoKeywords["vacation.jpg"]?.targetFolder)
    }

    @Test
    fun `organizer sanitizes AI folder names and blocks path traversal`() {
        assertEquals("Tax 2026", FileOrganizerPlanner.sanitizeFolderName("Tax 2026"))
        assertEquals("Work/Reports", FileOrganizerPlanner.sanitizeFolderName("Work/Reports/Extra"))
        assertEquals("secret", FileOrganizerPlanner.sanitizeFolderName("../../secret"))
        assertEquals("CleanName", FileOrganizerPlanner.sanitizeFolderName("Clean:*?\"<>|Name"))
        assertNull(FileOrganizerPlanner.sanitizeFolderName("../.."))

        val basePlan = FileOrganizerPlanner.buildPlan(
            listOf(OrganizerFileItem("1", "scan1.pdf", "application/pdf", 500)),
            smartKeywords = false,
            flatFolders = true
        )
        val (updated, count) = FileOrganizerPlanner.applyAiSuggestions(
            basePlan,
            """Here you go: {"scan1.pdf": "Medical/Records"}"""
        )
        assertEquals(1, count)
        assertEquals("Medical/Records", updated.first().targetFolder)

        val (unchanged, zeroCount) = FileOrganizerPlanner.applyAiSuggestions(basePlan, "not valid json at all")
        assertEquals(0, zeroCount)
        assertEquals("PDFs", unchanged.first().targetFolder)
    }
}
