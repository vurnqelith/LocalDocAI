package com.localdoc.ai.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        DocumentEntity::class,
        DocumentPageEntity::class,
        ChunkEntity::class,
        LocalModelEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class LocalDocDatabase : RoomDatabase() {
    abstract fun documentDao(): DocumentDao
    abstract fun chunkDao(): ChunkDao
    abstract fun modelDao(): ModelDao
    abstract fun chatDao(): ChatDao

    companion object {
        const val DATABASE_NAME = "localdoc_ai.db"
    }
}
