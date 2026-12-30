package com.localdoc.ai.di

import android.content.Context
import androidx.room.Room
import com.localdoc.ai.data.local.db.ChatDao
import com.localdoc.ai.data.local.db.ChunkDao
import com.localdoc.ai.data.local.db.DocumentDao
import com.localdoc.ai.data.local.db.LocalDocDatabase
import com.localdoc.ai.data.local.db.ModelDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): LocalDocDatabase {
        return Room.databaseBuilder(
            context,
            LocalDocDatabase::class.java,
            LocalDocDatabase.DATABASE_NAME
        )
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideDocumentDao(db: LocalDocDatabase): DocumentDao = db.documentDao()

    @Provides
    fun provideChunkDao(db: LocalDocDatabase): ChunkDao = db.chunkDao()

    @Provides
    fun provideModelDao(db: LocalDocDatabase): ModelDao = db.modelDao()

    @Provides
    fun provideChatDao(db: LocalDocDatabase): ChatDao = db.chatDao()
}
