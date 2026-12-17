package com.tkr.voicestudio.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProjectEntity::class,
        ScriptDocumentEntity::class,
        ScriptBlockEntity::class,
        TakeItemEntity::class,
        AudioAssetEntity::class,
        CutRegionEntity::class,
        LockRegionEntity::class,
        TranscriptCueEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class TkrVoiceDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao
    abstract fun scriptDao(): ScriptDao
    abstract fun takeDao(): TakeDao
    abstract fun audioAssetDao(): AudioAssetDao
    abstract fun regionDao(): RegionDao
    abstract fun transcriptDao(): TranscriptDao

    companion object {
        private const val DB_NAME = "tkr_voice_studio.db"

        @Volatile
        private var INSTANCE: TkrVoiceDatabase? = null

        fun getInstance(context: Context): TkrVoiceDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TkrVoiceDatabase::class.java,
                    DB_NAME
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
