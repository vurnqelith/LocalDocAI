package com.localdoc.ai.data.repository

import com.localdoc.ai.data.local.db.ChatDao
import com.localdoc.ai.data.local.db.ChatMessageEntity
import com.localdoc.ai.data.local.db.ChatSessionEntity
import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatSession
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.MessageRole
import com.localdoc.ai.domain.repository.ChatRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val chatDao: ChatDao
) : ChatRepository {

    private val json = Json { encodeDefaults = true }

    override fun observeSessions(): Flow<List<ChatSession>> =
        chatDao.observeSessions().map { list -> list.map { it.toDomain() } }

    override fun observeMessages(sessionId: Long): Flow<List<ChatMessage>> =
        chatDao.observeMessages(sessionId).map { list -> list.map { it.toDomain() } }

    override suspend fun getSessionById(sessionId: Long): ChatSession? =
        chatDao.getSessionById(sessionId)?.toDomain()

    override suspend fun getOrCreateSessionForDocuments(
        documentIds: List<Long>,
        title: String,
        docsSummary: String
    ): ChatSession {
        val sorted = documentIds.distinct().sorted()
        val key = json.encodeToString(sorted)
        val existing = chatDao.findLatestByDocumentIds(key)
        if (existing != null) return existing.toDomain()
        return createSession(sorted, title, docsSummary)
    }

    override suspend fun createSession(
        documentIds: List<Long>,
        title: String,
        docsSummary: String
    ): ChatSession {
        val now = System.currentTimeMillis()
        val sorted = documentIds.distinct().sorted()
        val entity = ChatSessionEntity(
            title = title,
            documentIds = sorted,
            documentTitlesSummary = docsSummary,
            createdAt = now,
            updatedAt = now
        )
        val id = chatDao.insertSession(entity)
        return entity.copy(id = id).toDomain()
    }

    override suspend fun insertMessage(
        sessionId: Long,
        role: MessageRole,
        content: String,
        citations: List<CitationSource>,
        isStreaming: Boolean
    ): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                citations = citations,
                isStreaming = isStreaming,
                tokensPerSecond = 0f,
                createdAt = now
            )
        )
        chatDao.touchSession(sessionId, now)
        return id
    }

    override suspend fun updateStreamingMessage(
        messageId: Long,
        content: String,
        citations: List<CitationSource>,
        isStreaming: Boolean,
        tokensPerSecond: Float
    ) {
        chatDao.updateMessage(messageId, content, citations, isStreaming, tokensPerSecond)
    }

    override suspend fun getMessages(sessionId: Long): List<ChatMessage> =
        chatDao.getMessages(sessionId).map { it.toDomain() }

    override suspend fun deleteSession(sessionId: Long) {
        chatDao.deleteSession(sessionId)
    }

    override suspend fun renameSession(sessionId: Long, newTitle: String) {
        chatDao.renameSession(sessionId, newTitle.trim(), System.currentTimeMillis())
    }

    private fun ChatSessionEntity.toDomain() = ChatSession(
        id = id,
        title = title,
        documentIds = documentIds,
        documentTitlesSummary = documentTitlesSummary,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun ChatMessageEntity.toDomain() = ChatMessage(
        id = id,
        sessionId = sessionId,
        role = role,
        content = content,
        citations = citations,
        isStreaming = isStreaming,
        tokensPerSecond = tokensPerSecond,
        createdAt = createdAt
    )
}
