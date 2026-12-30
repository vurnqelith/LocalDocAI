package com.localdoc.ai.data.local.db

import androidx.room.TypeConverter
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.DocumentFormat
import com.localdoc.ai.domain.model.IndexingStatus
import com.localdoc.ai.domain.model.MessageRole
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Converters {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @TypeConverter
    fun floatArrayToByteArray(values: FloatArray?): ByteArray {
        if (values == null || values.isEmpty()) return ByteArray(0)
        val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) {
            buffer.putFloat(v)
        }
        return buffer.array()
    }

    @TypeConverter
    fun byteArrayToFloatArray(bytes: ByteArray?): FloatArray {
        if (bytes == null || bytes.isEmpty()) return FloatArray(0)
        val count = bytes.size / 4
        val out = FloatArray(count)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            out[i] = buffer.float
        }
        return out
    }

    @TypeConverter
    fun fromDocumentFormat(value: DocumentFormat): String = value.name

    @TypeConverter
    fun toDocumentFormat(value: String): DocumentFormat =
        runCatching { DocumentFormat.valueOf(value) }.getOrDefault(DocumentFormat.TXT)

    @TypeConverter
    fun fromIndexingStatus(value: IndexingStatus): String = value.name

    @TypeConverter
    fun toIndexingStatus(value: String): IndexingStatus =
        runCatching { IndexingStatus.valueOf(value) }.getOrDefault(IndexingStatus.PENDING)

    @TypeConverter
    fun fromMessageRole(value: MessageRole): String = value.name

    @TypeConverter
    fun toMessageRole(value: String): MessageRole =
        runCatching { MessageRole.valueOf(value) }.getOrDefault(MessageRole.USER)

    @TypeConverter
    fun fromLongList(list: List<Long>): String = json.encodeToString(list)

    @TypeConverter
    fun toLongList(raw: String): List<Long> =
        runCatching { json.decodeFromString<List<Long>>(raw) }.getOrDefault(emptyList())

    @TypeConverter
    fun fromCitations(list: List<CitationSource>): String = json.encodeToString(list)

    @TypeConverter
    fun toCitations(raw: String): List<CitationSource> =
        runCatching { json.decodeFromString<List<CitationSource>>(raw) }.getOrDefault(emptyList())
}
