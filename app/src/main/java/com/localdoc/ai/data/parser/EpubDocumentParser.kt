package com.localdoc.ai.data.parser

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.localdoc.ai.domain.model.DocumentFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Pure-Kotlin lightweight EPUB parser (ZIP + XmlPullParser + Jsoup).
 * Avoids heavy desktop EPUB libraries to stay well under 6GB RAM constraints.
 */
@Singleton
class EpubDocumentParser @Inject constructor(
    @ApplicationContext private val context: Context
) : DocumentParser {

    override val supportedFormats: Set<DocumentFormat> = setOf(DocumentFormat.EPUB)

    override suspend fun parse(
        uri: Uri,
        fileName: String,
        enableOcrFallback: Boolean,
        onProgress: suspend (progress: Float, stage: String) -> Unit
    ): ParsedDocument = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("epub_parse_", ".epub", context.cacheDir)
        try {
            onProgress(0.05f, "Opening EPUB container...")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
            } ?: error("Cannot open EPUB URI: $uri")

            ZipFile(tempFile).use { zip ->
                val containerEntry = zip.getEntry("META-INF/container.xml")
                    ?: error("Invalid EPUB: missing META-INF/container.xml")
                val opfPath = zip.getInputStream(containerEntry).use { parseContainerOpfPath(it) }
                    ?: error("Invalid EPUB: rootfile path missing")
                val opfDir = opfPath.substringBeforeLast('/', "")
                val opfEntry = zip.getEntry(opfPath)
                    ?: error("Invalid EPUB: missing OPF at $opfPath")

                val opf = zip.getInputStream(opfEntry).use { parseOpf(it) }
                val title = opf.title.ifBlank { fileName.substringBeforeLast('.') }
                val spineItems = opf.spineIds.mapNotNull { opf.manifest[it] }
                val total = spineItems.size.coerceAtLeast(1)
                val pages = mutableListOf<ParsedPage>()

                var pageNumber = 1
                spineItems.forEachIndexed { idx, href ->
                    coroutineContext.ensureActive()
                    val resolvedPath = resolveZipPath(opfDir, href.substringBefore('#'))
                    val entry = zip.getEntry(resolvedPath)
                        ?: zip.getEntry(resolvedPath.removePrefix("/"))
                        ?: return@forEachIndexed

                    onProgress(
                        0.1f + (idx.toFloat() / total) * 0.85f,
                        "Extracting chapter ${idx + 1} of $total..."
                    )

                    val html = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val doc = Jsoup.parse(html)
                    doc.select("script, style, nav").remove()
                    val chapterTitle = doc.selectFirst("h1, h2, h3, title")?.text()?.trim()
                        ?.takeIf { it.isNotBlank() }?.take(80)
                        ?: "Chapter ${idx + 1}"

                    val text = extractCleanParagraphs(doc.body()?.text().orEmpty(), doc)
                    if (text.length >= 20) {
                        pages.add(
                            ParsedPage(
                                pageNumber = pageNumber++,
                                chapterTitle = chapterTitle,
                                text = text,
                                isOcrExtracted = false
                            )
                        )
                    }
                }

                ParsedDocument(title = title, pages = pages, ocrPagesCount = 0)
            }
        } finally {
            tempFile.delete()
        }
    }

    private fun extractCleanParagraphs(fallback: String, doc: org.jsoup.nodes.Document): String {
        val blocks = doc.select("h1, h2, h3, h4, p, li, blockquote, pre")
        if (blocks.isEmpty()) return fallback.trim()
        val sb = StringBuilder()
        blocks.forEach { el ->
            val t = el.text().trim()
            if (t.isNotBlank()) {
                if (el.tagName().startsWith("h")) {
                    sb.append("\n## ").append(t).append("\n\n")
                } else {
                    sb.append(t).append("\n\n")
                }
            }
        }
        return sb.toString().replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun resolveZipPath(baseDir: String, href: String): String {
        val decoded = runCatching { java.net.URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)
        val combined = if (baseDir.isBlank()) decoded else "$baseDir/$decoded"
        val parts = mutableListOf<String>()
        combined.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/")
    }

    private data class OpfData(
        val title: String,
        val manifest: Map<String, String>,
        val spineIds: List<String>
    )

    private fun parseContainerOpfPath(input: java.io.InputStream): String? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name.endsWith("rootfile")) {
                val path = parser.getAttributeValue(null, "full-path")
                if (!path.isNullOrBlank()) return path
            }
        }
        return null
    }

    private fun parseOpf(input: java.io.InputStream): OpfData {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        var title = ""
        val manifest = mutableMapOf<String, String>()
        val spine = mutableListOf<String>()
        var insideTitle = false

        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name.lowercase()
                    when {
                        name == "dc:title" || name.endsWith(":title") || name == "title" -> {
                            insideTitle = true
                        }
                        name == "item" || name.endsWith(":item") -> {
                            val id = parser.getAttributeValue(null, "id")
                            val href = parser.getAttributeValue(null, "href")
                            val mediaType = parser.getAttributeValue(null, "media-type").orEmpty()
                            if (!id.isNullOrBlank() && !href.isNullOrBlank() &&
                                (mediaType.contains("html") || href.endsWith(".xhtml") || href.endsWith(".html") || href.endsWith(".htm"))
                            ) {
                                manifest[id] = href
                            }
                        }
                        name == "itemref" || name.endsWith(":itemref") -> {
                            val idref = parser.getAttributeValue(null, "idref")
                            if (!idref.isNullOrBlank()) spine.add(idref)
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    if (insideTitle && title.isBlank()) {
                        title = parser.text?.trim().orEmpty()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (insideTitle) insideTitle = false
                }
            }
        }
        return OpfData(title, manifest, spine)
    }
}
