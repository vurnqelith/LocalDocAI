package com.localdoc.ai.di

import com.localdoc.ai.data.repository.ChatRepositoryImpl
import com.localdoc.ai.data.repository.DocumentRepositoryImpl
import com.localdoc.ai.data.repository.ModelRepositoryImpl
import com.localdoc.ai.data.repository.SettingsRepositoryImpl
import com.localdoc.ai.domain.repository.ChatRepository
import com.localdoc.ai.domain.repository.DocumentRepository
import com.localdoc.ai.domain.repository.ModelRepository
import com.localdoc.ai.domain.repository.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {

    @Binds
    @Singleton
    abstract fun bindDocumentRepository(impl: DocumentRepositoryImpl): DocumentRepository

    @Binds
    @Singleton
    abstract fun bindModelRepository(impl: ModelRepositoryImpl): ModelRepository

    @Binds
    @Singleton
    abstract fun bindChatRepository(impl: ChatRepositoryImpl): ChatRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository
}
