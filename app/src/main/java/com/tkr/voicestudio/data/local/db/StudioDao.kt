package com.tkr.voicestudio.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    fun observeProject(projectId: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :projectId LIMIT 1")
    suspend fun getProjectById(projectId: String): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: ProjectEntity)

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("UPDATE projects SET activeMode = :mode, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun updateActiveMode(projectId: String, mode: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE projects SET activeAssetRole = :role, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun updateActiveAssetRole(projectId: String, role: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE projects SET lastPlayheadSec = :playheadSec WHERE id = :projectId")
    suspend fun updateLastPlayhead(projectId: String, playheadSec: Double)

    @Query("UPDATE projects SET silenceEdgeEnabled = :enabled, silenceThresholdDb = :thresholdDb, silenceMinDurationSec = :minDurSec, silenceKeepGapSec = :keepGapSec, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun updateSilenceConfig(
        projectId: String,
        enabled: Boolean,
        thresholdDb: Float,
        minDurSec: Float,
        keepGapSec: Float,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE projects SET sttProviderOverride = :provider, sttLanguageCode = :langCode, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun updateSttConfig(
        projectId: String,
        provider: String?,
        langCode: String,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE projects SET title = :title, updatedAt = :updatedAt WHERE id = :projectId")
    suspend fun renameProject(projectId: String, title: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProjectById(projectId: String)
}

@Dao
interface ScriptDao {
    @Query("SELECT * FROM script_documents WHERE projectId = :projectId LIMIT 1")
    fun observeScriptDocument(projectId: String): Flow<ScriptDocumentEntity?>

    @Query("SELECT * FROM script_documents WHERE projectId = :projectId LIMIT 1")
    suspend fun getScriptDocument(projectId: String): ScriptDocumentEntity?

    @Query("SELECT * FROM script_blocks WHERE projectId = :projectId ORDER BY orderIndex ASC")
    fun observeScriptBlocks(projectId: String): Flow<List<ScriptBlockEntity>>

    @Query("SELECT * FROM script_blocks WHERE projectId = :projectId ORDER BY orderIndex ASC")
    suspend fun getScriptBlocks(projectId: String): List<ScriptBlockEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertScriptDocument(document: ScriptDocumentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertScriptBlocks(blocks: List<ScriptBlockEntity>)

    @Query("DELETE FROM script_blocks WHERE projectId = :projectId")
    suspend fun deleteScriptBlocksForProject(projectId: String)

    @Query("DELETE FROM script_documents WHERE projectId = :projectId")
    suspend fun deleteScriptDocumentForProject(projectId: String)

    @Query("UPDATE script_documents SET scrollMode = :scrollMode, autoScrollSpeed = :speed, updatedAt = :updatedAt WHERE projectId = :projectId")
    suspend fun updateScrollSettings(
        projectId: String,
        scrollMode: String,
        speed: Float,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("UPDATE script_documents SET activeBlockIndex = :index WHERE projectId = :projectId")
    suspend fun updateActiveBlockIndex(projectId: String, index: Int)

    @Transaction
    suspend fun replaceProjectScript(document: ScriptDocumentEntity, blocks: List<ScriptBlockEntity>) {
        deleteScriptBlocksForProject(document.projectId)
        deleteScriptDocumentForProject(document.projectId)
        upsertScriptDocument(document)
        if (blocks.isNotEmpty()) {
            insertScriptBlocks(blocks)
        }
    }
}

@Dao
interface TakeDao {
    @Query("SELECT * FROM take_items WHERE projectId = :projectId ORDER BY orderIndex ASC, createdAt ASC")
    fun observeTakes(projectId: String): Flow<List<TakeItemEntity>>

    @Query("SELECT * FROM take_items WHERE projectId = :projectId ORDER BY orderIndex ASC, createdAt ASC")
    suspend fun getTakes(projectId: String): List<TakeItemEntity>

    @Query("SELECT * FROM take_items WHERE id = :takeId LIMIT 1")
    suspend fun getTakeById(takeId: String): TakeItemEntity?

    @Query("SELECT COALESCE(MAX(orderIndex), -1) + 1 FROM take_items WHERE projectId = :projectId")
    suspend fun getNextOrderIndex(projectId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTake(take: TakeItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTakes(takes: List<TakeItemEntity>)

    @Query("UPDATE take_items SET status = :status WHERE id = :takeId")
    suspend fun updateTakeStatus(takeId: String, status: String)

    @Query("DELETE FROM take_items WHERE id = :takeId")
    suspend fun deleteTakeById(takeId: String)
}

@Dao
interface AudioAssetDao {
    @Query("SELECT * FROM audio_assets WHERE projectId = :projectId ORDER BY createdAt DESC")
    fun observeAssets(projectId: String): Flow<List<AudioAssetEntity>>

    @Query("SELECT * FROM audio_assets WHERE projectId = :projectId ORDER BY createdAt DESC")
    suspend fun getAssets(projectId: String): List<AudioAssetEntity>

    @Query("SELECT * FROM audio_assets WHERE id = :assetId LIMIT 1")
    suspend fun getAssetById(assetId: String): AudioAssetEntity?

    @Query("SELECT * FROM audio_assets WHERE projectId = :projectId AND role = :role ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestAssetByRole(projectId: String, role: String): AudioAssetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAsset(asset: AudioAssetEntity)

    @Query("UPDATE audio_assets SET waveformCachePath = :cachePath WHERE id = :assetId")
    suspend fun updateWaveformCachePath(assetId: String, cachePath: String)

    @Query("DELETE FROM audio_assets WHERE id = :assetId")
    suspend fun deleteAssetById(assetId: String)
}

@Dao
interface RegionDao {
    @Query("SELECT * FROM cut_regions WHERE projectId = :projectId AND assetRole = :assetRole ORDER BY startSec ASC")
    fun observeCutRegions(projectId: String, assetRole: String): Flow<List<CutRegionEntity>>

    @Query("SELECT * FROM cut_regions WHERE projectId = :projectId AND assetRole = :assetRole ORDER BY startSec ASC")
    suspend fun getCutRegions(projectId: String, assetRole: String): List<CutRegionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCutRegion(region: CutRegionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCutRegions(regions: List<CutRegionEntity>)

    @Query("DELETE FROM cut_regions WHERE id = :regionId")
    suspend fun deleteCutRegionById(regionId: String)

    @Query("DELETE FROM cut_regions WHERE projectId = :projectId AND assetRole = :assetRole AND source = :source")
    suspend fun deleteCutRegionsBySource(projectId: String, assetRole: String, source: String)

    @Query("DELETE FROM cut_regions WHERE projectId = :projectId AND assetRole = :assetRole")
    suspend fun deleteAllCutRegions(projectId: String, assetRole: String)

    @Transaction
    suspend fun replaceCutRegions(projectId: String, assetRole: String, regions: List<CutRegionEntity>) {
        deleteAllCutRegions(projectId, assetRole)
        if (regions.isNotEmpty()) {
            upsertCutRegions(regions)
        }
    }

    @Query("SELECT * FROM lock_regions WHERE projectId = :projectId AND assetRole = :assetRole ORDER BY startSec ASC")
    fun observeLockRegions(projectId: String, assetRole: String): Flow<List<LockRegionEntity>>

    @Query("SELECT * FROM lock_regions WHERE projectId = :projectId AND assetRole = :assetRole ORDER BY startSec ASC")
    suspend fun getLockRegions(projectId: String, assetRole: String): List<LockRegionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLockRegion(region: LockRegionEntity)

    @Query("DELETE FROM lock_regions WHERE id = :regionId")
    suspend fun deleteLockRegionById(regionId: String)
}

@Dao
interface TranscriptDao {
    @Query("SELECT * FROM transcript_cues WHERE projectId = :projectId AND stage = :stage ORDER BY orderIndex ASC, startSec ASC")
    fun observeCues(projectId: String, stage: String): Flow<List<TranscriptCueEntity>>

    @Query("SELECT * FROM transcript_cues WHERE projectId = :projectId AND stage = :stage ORDER BY orderIndex ASC, startSec ASC")
    suspend fun getCues(projectId: String, stage: String): List<TranscriptCueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCue(cue: TranscriptCueEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCues(cues: List<TranscriptCueEntity>)

    @Query("DELETE FROM transcript_cues WHERE id = :cueId")
    suspend fun deleteCueById(cueId: String)

    @Query("DELETE FROM transcript_cues WHERE projectId = :projectId AND stage = :stage")
    suspend fun deleteCuesForStage(projectId: String, stage: String)

    @Transaction
    suspend fun replaceStageCues(projectId: String, stage: String, cues: List<TranscriptCueEntity>) {
        deleteCuesForStage(projectId, stage)
        if (cues.isNotEmpty()) {
            upsertCues(cues)
        }
    }
}
