package com.localdoc.ai.domain.repository

import com.localdoc.ai.domain.model.ChatMessage
import com.localdoc.ai.domain.model.ChatSession
import com.localdoc.ai.domain.model.CitationSource
import com.localdoc.ai.domain.model.MessageRole
import kotlinx.coroutines.flow.Flow

interface ChatRepository {
    fun observeSessions(): Flow<List<ChatSession>>
    fun observeMessages(sessionId: Long): Flow<List<ChatMessage>>
    suspend fun getSessionById(sessionId: Long): ChatSession?
    suspend fun getOrCreateSessionForDocuments(documentIds: List<Long>, title: String, docsSummary: String): ChatSession
    suspend fun createSession(documentIds: List<Long>, title: String, docsSummary: String): ChatSession
    suspend fun insertMessage(
        sessionId: Long,
        role: MessageRole,
        content: String,
        citations: List<CitationSource> = emptyList(),
        isStreaming: Boolean = false
    ): Long

    suspend fun updateStreamingMessage(
        messageId: Long,
        content: String,
        citations: List<CitationSource>,
        isStreaming: Boolean,
        tokensPerSecond: Float = 0f
    )

    suspend fun getMessages(sessionId: Long): List<ChatMessage>
    suspend fun deleteSession(sessionId: Long)
    suspend fun renameSession(sessionId: Long, newTitle: String)
}
