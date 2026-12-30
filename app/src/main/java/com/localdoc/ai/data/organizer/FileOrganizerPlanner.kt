package com.localdoc.ai.data.organizer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.util.Locale

data class OrganizerFileItem(
    val documentId: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long
)

data class PlannedMove(
    val item: OrganizerFileItem,
    val targetFolder: String,
    val reason: String,
    val selected: Boolean = true
)

@Serializable
data class MovedFileRecord(
    val documentId: String,
    val fileName: String,
    val fromParentId: String,
    val toParentId: String,
    val targetFolder: String
)

/**
 * Pure Kotlin file categorization planner with optional AI refinement.
 * Never deletes or mutates files — only computes safe destination folder names.
 */
object FileOrganizerPlanner {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val financeKeywords = listOf(
        "invoice", "receipt", "bill", "statement", "tax", "itr", "gst",
        "salary", "payslip", "bank", "payment", "refund", "upi", "order_summary"
    )
    private val studyWorkKeywords = listOf(
        "resume", "cv", "notes", "lecture", "syllabus", "assignment",
        "homework", "contract", "agreement", "offer_letter", "report", "proposal", "thesis"
    )

    private val pdfExts = setOf("pdf")
    private val docExts = setOf("doc", "docx", "odt", "rtf", "txt", "md")
    private val sheetExts = setOf("xls", "xlsx", "ods", "csv", "tsv")
    private val slideExts = setOf("ppt", "pptx", "odp", "key")
    private val ebookExts = setOf("epub", "mobi", "azw", "azw3", "fb2", "djvu")
    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "svg")
    private val videoExts = setOf("mp4", "mkv", "mov", "avi", "webm", "flv", "3gp")
    private val audioExts = setOf("mp3", "wav", "m4a", "flac", "ogg", "aac", "opus")
    private val archiveExts = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
    private val apkExts = setOf("apk", "apks", "xapk")
    private val codeExts = setOf(
        "kt", "java", "py", "js", "ts", "html", "htm", "css", "json", "xml",
        "yaml", "yml", "sql", "sh", "c", "cpp", "h", "rs", "go", "gguf", "onnx"
    )

    fun buildPlan(
        items: List<OrganizerFileItem>,
        smartKeywords: Boolean = true,
        flatFolders: Boolean = false
    ): List<PlannedMove> {
        return items
            .filter { !it.name.startsWith(".") }
            .sortedBy { it.name.lowercase(Locale.US) }
            .map { item ->
                val (folder, reason) = categorize(item, smartKeywords, flatFolders)
                PlannedMove(item = item, targetFolder = folder, reason = reason, selected = true)
            }
    }

    fun categorize(
        item: OrganizerFileItem,
        smartKeywords: Boolean = true,
        flatFolders: Boolean = false
    ): Pair<String, String> {
        val lowerName = item.name.lowercase(Locale.US)
        val ext = lowerName.substringAfterLast('.', missingDelimiterValue = "")

        if (smartKeywords && ext in (pdfExts + docExts + sheetExts)) {
            financeKeywords.firstOrNull { lowerName.contains(it) }?.let { kw ->
                val folder = if (flatFolders) "Finance & Receipts" else "Documents/Finance & Receipts"
                return folder to "Matched keyword \"$kw\""
            }
            studyWorkKeywords.firstOrNull { lowerName.contains(it) }?.let { kw ->
                val folder = if (flatFolders) "Study & Work" else "Documents/Study & Work"
                return folder to "Matched keyword \"$kw\""
            }
        }

        return when {
            ext in pdfExts -> (if (flatFolders) "PDFs" else "Documents/PDFs") to "PDF file"
            ext in ebookExts -> (if (flatFolders) "E-Books" else "Documents/E-Books") to "E-book (.$ext)"
            ext in sheetExts -> (if (flatFolders) "Spreadsheets" else "Documents/Spreadsheets") to "Spreadsheet (.$ext)"
            ext in slideExts -> (if (flatFolders) "Presentations" else "Documents/Presentations") to "Presentation (.$ext)"
            ext in docExts -> (if (flatFolders) "Text & Docs" else "Documents/Text & Docs") to "Document (.$ext)"
            ext in imageExts || item.mimeType.startsWith("image/") ->
                (if (flatFolders) "Images" else "Media/Images") to "Image"
            ext in videoExts || item.mimeType.startsWith("video/") ->
                (if (flatFolders) "Videos" else "Media/Videos") to "Video"
            ext in audioExts || item.mimeType.startsWith("audio/") ->
                (if (flatFolders) "Audio" else "Media/Audio") to "Audio"
            ext in archiveExts -> "Archives" to "Archive (.$ext)"
            ext in apkExts -> "Apps (APKs)" to "Android package"
            ext in codeExts -> "Code & Models" to "Developer / AI file (.$ext)"
            else -> "Other" to if (ext.isNotBlank()) "File (.$ext)" else "Unclassified file"
        }
    }

    /**
     * Safely applies optional AI-suggested folder mapping (JSON object: {"filename": "FolderName"}).
     * Invalid or unsafe folder names are sanitized or ignored.
     */
    fun applyAiSuggestions(
        currentPlan: List<PlannedMove>,
        rawModelOutput: String
    ): Pair<List<PlannedMove>, Int> {
        val jsonSnippet = Regex("""\{[\s\S]*\}""").find(rawModelOutput)?.value ?: return currentPlan to 0
        val obj: JsonObject = runCatching { json.parseToJsonElement(jsonSnippet).jsonObject }
            .getOrNull() ?: return currentPlan to 0

        val suggestions = mutableMapOf<String, String>()
        for ((k, v) in obj) {
            val rawFolder = (v as? JsonPrimitive)?.contentOrNull ?: continue
            val cleanFolder = sanitizeFolderName(rawFolder) ?: continue
            suggestions[k.trim().lowercase(Locale.US)] = cleanFolder
        }
        if (suggestions.isEmpty()) return currentPlan to 0

        var updatedCount = 0
        val updated = currentPlan.map { move ->
            val suggested = suggestions[move.item.name.trim().lowercase(Locale.US)]
            if (suggested != null && suggested != move.targetFolder) {
                updatedCount++
                move.copy(targetFolder = suggested, reason = "AI suggested")
            } else {
                move
            }
        }
        return updated to updatedCount
    }

    fun sanitizeFolderName(raw: String): String? {
        val cleaned = raw
            .replace("..", "")
            .replace('\\', '/')
            .split('/')
            .map { seg ->
                seg.replace(Regex("""[:*?"<>|\u0000-\u001F]"""), "")
                    .trim()
                    .take(28)
            }
            .filter { it.isNotBlank() && it != "." }
            .take(2)
            .joinToString("/")
        return cleaned.takeIf { it.isNotBlank() }
    }
}
