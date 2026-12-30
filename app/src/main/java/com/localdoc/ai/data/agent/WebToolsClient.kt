package com.localdoc.ai.data.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String
)

/**
 * Zero-API-key web search and page reader for opt-in online agentic mode.
 *
 * Security & privacy safeguards:
 *  - Every method requires `onlineAllowed == true`; when OFF, zero sockets are opened.
 *  - Blocks non-HTTP(S) schemes and private/loopback/link-local hosts (SSRF protection).
 *  - Enforces strict 8s timeouts, 512 KB download cap, and max 3 redirects.
 */
@Singleton
class WebToolsClient @Inject constructor() {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun webSearch(
        query: String,
        onlineAllowed: Boolean,
        maxResults: Int = 5
    ): Result<List<WebSearchResult>> = withContext(Dispatchers.IO) {
        if (!onlineAllowed) {
            return@withContext Result.failure(
                IllegalStateException("Online Web Tools are turned OFF in Settings.")
            )
        }
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Search query is empty."))
        }

        runCatching {
            val ddgResults = searchDuckDuckGo(trimmed, maxResults)
            if (ddgResults.isNotEmpty()) ddgResults else searchWikipedia(trimmed, maxResults)
        }
    }

    suspend fun fetchWebpage(
        rawUrl: String,
        onlineAllowed: Boolean,
        maxChars: Int = 2200
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!onlineAllowed) {
            return@withContext Result.failure(
                IllegalStateException("Online Web Tools are turned OFF in Settings.")
            )
        }
        runCatching {
            val safeUrl = validatePublicHttpUrl(rawUrl.trim())
            val html = httpGet(safeUrl.toString())
            val doc = Jsoup.parse(html, safeUrl.toString())
            doc.select("script, style, nav, footer, header, aside, noscript, svg, form").remove()
            val title = doc.title().trim()
            val bodyText = doc.body()?.text()?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            require(bodyText.isNotBlank()) { "Page returned no readable text." }

            val truncated = if (bodyText.length > maxChars) {
                bodyText.take(maxChars).trimEnd() + "…"
            } else {
                bodyText
            }
            buildString {
                if (title.isNotBlank()) appendLine("Title: $title")
                appendLine("URL: $safeUrl")
                appendLine()
                append(truncated)
            }
        }
    }

    private fun searchDuckDuckGo(query: String, maxResults: Int): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val html = httpGet("https://html.duckduckgo.com/html/?q=$encoded")
        val doc = Jsoup.parse(html)
        val results = mutableListOf<WebSearchResult>()

        for (element in doc.select(".result")) {
            val linkEl = element.selectFirst(".result__a") ?: continue
            val title = linkEl.text().trim()
            val rawHref = linkEl.attr("href").trim()
            val resolvedUrl = unwrapDuckDuckGoUrl(rawHref)
            val snippet = element.selectFirst(".result__snippet")?.text()?.trim().orEmpty()
            if (title.isNotBlank() && resolvedUrl.startsWith("http")) {
                results.add(WebSearchResult(title = title, url = resolvedUrl, snippet = snippet))
                if (results.size >= maxResults) break
            }
        }
        return results
    }

    private fun searchWikipedia(query: String, maxResults: Int): List<WebSearchResult> {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val apiUrl =
            "https://en.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=$maxResults&namespace=0&format=json"
        val body = httpGet(apiUrl)
        val root = json.parseToJsonElement(body).jsonArray
        if (root.size < 4) return emptyList()
        val titles = root[1].jsonArray
        val descriptions = root[2].jsonArray
        val urls = root[3].jsonArray

        return buildList {
            val count = minOf(titles.size, descriptions.size, urls.size, maxResults)
            for (i in 0 until count) {
                val title = titles[i].jsonPrimitive.content
                val snippet = descriptions[i].jsonPrimitive.content
                val url = urls[i].jsonPrimitive.content
                if (title.isNotBlank() && url.startsWith("http")) {
                    add(WebSearchResult(title = title, url = url, snippet = snippet))
                }
            }
        }
    }

    private fun httpGet(urlString: String, redirectsLeft: Int = MAX_REDIRECTS): String {
        val uri = validatePublicHttpUrl(urlString)
        val conn = (URL(uri.toString()).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "text/html,application/json,text/plain;q=0.9,*/*;q=0.5")
        }
        try {
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                    ?: error("HTTP $code redirect without Location header.")
                if (redirectsLeft <= 0) error("Too many redirects.")
                val nextUrl = uri.resolve(location).toString()
                return httpGet(nextUrl, redirectsLeft - 1)
            }
            if (code !in 200..299) {
                error("HTTP $code fetching ${uri.host}")
            }
            val input = conn.inputStream
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (total < MAX_BODY_BYTES) {
                val read = input.read(buffer, 0, minOf(buffer.size, MAX_BODY_BYTES - total))
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
            return out.toString(StandardCharsets.UTF_8.name())
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TIMEOUT_MS = 8_000
        private const val MAX_BODY_BYTES = 512 * 1024
        private const val MAX_REDIRECTS = 3
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) LocalDocAI/1.3 (+https://github.com/vurnqelith/LocalDocAI)"

        fun validatePublicHttpUrl(rawUrl: String): URI {
            val uri = URI(rawUrl)
            val scheme = uri.scheme?.lowercase()
            require(scheme == "http" || scheme == "https") {
                "Only http:// and https:// URLs are allowed."
            }
            val host = uri.host?.lowercase() ?: error("URL is missing a host.")
            require(host != "localhost" && !host.endsWith(".local")) {
                "Local network hosts are blocked for safety."
            }
            val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
            for (addr in addresses) {
                if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                    addr.isSiteLocalAddress || addr.isMulticastAddress
                ) {
                    error("Private or loopback addresses are blocked for safety.")
                }
            }
            return uri
        }

        fun unwrapDuckDuckGoUrl(href: String): String {
            if (href.startsWith("http://") || href.startsWith("https://")) return href
            val full = if (href.startsWith("//")) "https:$href" else return href
            val query = runCatching { URI(full).rawQuery }.getOrNull().orEmpty()
            val uddg = query.split("&")
                .firstOrNull { it.startsWith("uddg=") }
                ?.removePrefix("uddg=")
            return if (uddg != null) {
                runCatching { java.net.URLDecoder.decode(uddg, StandardCharsets.UTF_8.name()) }
                    .getOrDefault(full)
            } else {
                full
            }
        }
    }
}
