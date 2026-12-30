package com.localdoc.ai.core.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream

object UriUtils {
    fun takePersistableReadPermission(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
    }

    fun releasePersistableReadPermission(context: Context, uriString: String) {
        runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    fun queryDisplayName(resolver: ContentResolver, uri: Uri): String {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) {
                    return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "document"
    }

    fun queryFileSize(resolver: ContentResolver, uri: Uri): Long {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) {
                    return cursor.getLong(idx)
                }
            }
        }
        return runCatching {
            resolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0L) } ?: 0L
        }.getOrDefault(0L)
    }

    /**
     * Streams a SAF URI into a destination file in bounded 1MB buffers so copying
     * multi-GB .gguf models never allocates large heap arrays on 6GB RAM devices.
     */
    fun copyUriToFile(
        resolver: ContentResolver,
        uri: Uri,
        destination: File,
        expectedBytes: Long,
        onProgress: (Float) -> Unit
    ) {
        destination.parentFile?.mkdirs()
        val buffer = ByteArray(1024 * 1024) // 1 MB chunk
        var copied = 0L
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destination).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    if (expectedBytes > 0L) {
                        onProgress((copied.toFloat() / expectedBytes.toFloat()).coerceIn(0f, 1f))
                    }
                }
                output.fd.sync()
            }
        } ?: error("Unable to open input stream for $uri")
    }
}
