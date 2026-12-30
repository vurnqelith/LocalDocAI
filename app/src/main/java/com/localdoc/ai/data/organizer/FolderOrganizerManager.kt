package com.localdoc.ai.data.organizer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class OrganizerExecutionResult(
    val movedCount: Int,
    val failedCount: Int,
    val errors: List<String> = emptyList()
)

data class UndoSummary(
    val treeUriString: String,
    val records: List<MovedFileRecord>
)

/**
 * Safely scans, organizes, and reverts file moves strictly inside a user-selected
 * Storage Access Framework (`OpenDocumentTree`) folder. Zero broad storage permissions needed.
 */
@Singleton
class FolderOrganizerManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun persistTreePermission(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
    }

    suspend fun scanDirectFiles(treeUri: Uri): Result<List<OrganizerFileItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            val files = mutableListOf<OrganizerFileItem>()
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val name = cursor.getString(nameCol) ?: continue
                    val mime = cursor.getString(mimeCol).orEmpty()
                    val size = if (cursor.isNull(sizeCol)) 0L else cursor.getLong(sizeCol)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    if (name.startsWith(".")) continue
                    files.add(OrganizerFileItem(documentId = docId, name = name, mimeType = mime, sizeBytes = size))
                }
            } ?: error("Unable to read the selected folder. Please pick it again.")
            files
        }
    }

    suspend fun executeMoves(
        treeUri: Uri,
        moves: List<PlannedMove>,
        onProgress: (done: Int, total: Int, currentName: String) -> Unit
    ): OrganizerExecutionResult = withContext(Dispatchers.IO) {
        val selected = moves.filter { it.selected }
        if (selected.isEmpty()) return@withContext OrganizerExecutionResult(0, 0)

        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val folderCache = mutableMapOf<String, String>()
        val undoRecords = mutableListOf<MovedFileRecord>()
        val errors = mutableListOf<String>()
        var moved = 0
        var failed = 0

        selected.forEachIndexed { index, plan ->
            onProgress(index, selected.size, plan.item.name)
            runCatching {
                val targetParentId = getOrCreateFolderPath(treeUri, rootDocId, plan.targetFolder, folderCache)
                val targetParentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetParentId)
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, plan.item.documentId)
                val movedUri = DocumentsContract.moveDocument(
                    context.contentResolver,
                    fileUri,
                    rootDocUri,
                    targetParentUri
                ) ?: error("Provider declined move for ${plan.item.name}")
                val newDocId = runCatching { DocumentsContract.getDocumentId(movedUri) }
                    .getOrDefault(plan.item.documentId)
                undoRecords.add(
                    MovedFileRecord(
                        documentId = newDocId,
                        fileName = plan.item.name,
                        fromParentId = rootDocId,
                        toParentId = targetParentId,
                        targetFolder = plan.targetFolder
                    )
                )
                moved++
            }.onFailure { err ->
                failed++
                if (errors.size < 5) {
                    errors.add("${plan.item.name}: ${err.message ?: "move failed"}")
                }
            }
        }
        onProgress(selected.size, selected.size, "Done")

        if (undoRecords.isNotEmpty()) {
            saveUndoBatch(treeUri.toString(), undoRecords)
        }
        OrganizerExecutionResult(movedCount = moved, failedCount = failed, errors = errors)
    }

    fun getLastUndoBatch(): UndoSummary? {
        val treeStr = prefs.getString(KEY_UNDO_TREE, null) ?: return null
        val recordsJson = prefs.getString(KEY_UNDO_RECORDS, null) ?: return null
        val records = runCatching {
            json.decodeFromString<List<MovedFileRecord>>(recordsJson)
        }.getOrNull().orEmpty()
        return if (records.isNotEmpty()) UndoSummary(treeStr, records) else null
    }

    suspend fun undoLastBatch(): OrganizerExecutionResult = withContext(Dispatchers.IO) {
        val batch = getLastUndoBatch() ?: return@withContext OrganizerExecutionResult(0, 0)
        val treeUri = Uri.parse(batch.treeUriString)
        var restored = 0
        var failed = 0
        val errors = mutableListOf<String>()

        for (rec in batch.records) {
            runCatching {
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rec.documentId)
                val fromUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rec.toParentId)
                val originalUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rec.fromParentId)
                DocumentsContract.moveDocument(context.contentResolver, fileUri, fromUri, originalUri)
                    ?: error("Could not restore ${rec.fileName}")
                restored++
            }.onFailure { err ->
                failed++
                if (errors.size < 5) {
                    errors.add("${rec.fileName}: ${err.message ?: "undo failed"}")
                }
            }
        }
        clearUndoBatch()
        OrganizerExecutionResult(movedCount = restored, failedCount = failed, errors = errors)
    }

    private fun getOrCreateFolderPath(
        treeUri: Uri,
        rootDocId: String,
        relativePath: String,
        cache: MutableMap<String, String>
    ): String {
        val segments = relativePath.split('/').filter { it.isNotBlank() }
        var currentParentId = rootDocId
        var currentPath = ""
        for (segment in segments) {
            currentPath = if (currentPath.isEmpty()) segment else "$currentPath/$segment"
            val cached = cache[currentPath]
            if (cached != null) {
                currentParentId = cached
                continue
            }
            val existing = findChildFolderId(treeUri, currentParentId, segment)
            val folderId = existing ?: run {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentParentId)
                val created = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segment
                ) ?: error("Unable to create folder '$segment'")
                DocumentsContract.getDocumentId(created)
            }
            cache[currentPath] = folderId
            currentParentId = folderId
        }
        return currentParentId
    }

    private fun findChildFolderId(treeUri: Uri, parentDocId: String, folderName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val mime = cursor.getString(mimeCol)
                val name = cursor.getString(nameCol)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR &&
                    name.equals(folderName, ignoreCase = true)
                ) {
                    return cursor.getString(idCol)
                }
            }
        }
        return null
    }

    private fun saveUndoBatch(treeUriString: String, records: List<MovedFileRecord>) {
        prefs.edit()
            .putString(KEY_UNDO_TREE, treeUriString)
            .putString(KEY_UNDO_RECORDS, json.encodeToString(records))
            .apply()
    }

    private fun clearUndoBatch() {
        prefs.edit().remove(KEY_UNDO_TREE).remove(KEY_UNDO_RECORDS).apply()
    }

    companion object {
        private const val PREFS_NAME = "localdoc_organizer_undo"
        private const val KEY_UNDO_TREE = "last_tree_uri"
        private const val KEY_UNDO_RECORDS = "last_records_json"
    }
}
