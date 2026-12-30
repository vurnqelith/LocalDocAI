package com.localdoc.ai.data.worker

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class IndexingScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    fun enqueue(documentId: Long) {
        val request = OneTimeWorkRequestBuilder<DocumentIndexingWorker>()
            .setInputData(workDataOf(DocumentIndexingWorker.KEY_DOCUMENT_ID to documentId))
            .addTag(TAG_ALL_INDEXING)
            .addTag(tagFor(documentId))
            .build()

        workManager.enqueueUniqueWork(
            uniqueNameFor(documentId),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancel(documentId: Long) {
        workManager.cancelUniqueWork(uniqueNameFor(documentId))
    }

    fun cancelAll() {
        workManager.cancelAllWorkByTag(TAG_ALL_INDEXING)
    }

    private fun uniqueNameFor(documentId: Long) = "index_document_$documentId"
    private fun tagFor(documentId: Long) = "doc_$documentId"

    companion object {
        const val TAG_ALL_INDEXING = "localdoc_indexing_all"
    }
}
