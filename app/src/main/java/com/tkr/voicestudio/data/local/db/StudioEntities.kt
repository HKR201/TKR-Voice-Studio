package com.tkr.voicestudio.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object ProjectStatus {
    const val DRAFT = "DRAFT"
    const val COMPLETED = "COMPLETED"
}

object WorkspaceMode {
    const val RECORDER = "RECORDER"
    const val STAGE1_AUDIO = "STAGE1_AUDIO"
    const val STAGE2_SRT = "STAGE2_SRT"
}

object ScriptScrollMode {
    const val MANUAL = "MANUAL"
    const val AUTO = "AUTO"
}

object TakeStatus {
    const val SAVED_GREEN = "SAVED_GREEN"
    const val MARKED_ORANGE = "MARKED_ORANGE"
}

object AudioAssetRole {
    const val RAW_MASTER = "RAW_MASTER"
    const val ENHANCED_MASTER = "ENHANCED_MASTER"
    const val STAGE1_RENDERED = "STAGE1_RENDERED"
}

object CutRegionSource {
    const val MANUAL = "MANUAL"
    const val AUTO_SILENCE = "AUTO_SILENCE"
}

object TranscriptStage {
    const val STAGE1_ROUGH = "STAGE1_ROUGH"
    const val STAGE2_FINAL = "STAGE2_FINAL"
}

object TranscriptProvider {
    const val GEMINI = "GEMINI"
    const val GOOGLE_CLOUD = "GOOGLE_CLOUD"
    const val IMPORTED_SRT = "IMPORTED_SRT"
}

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val title: String,
    val status: String = ProjectStatus.DRAFT,
    val activeMode: String = WorkspaceMode.RECORDER,
    val activeAssetRole: String = AudioAssetRole.RAW_MASTER,
    val hasScript: Boolean = false,
    val keepRawTakesOnComplete: Boolean = false,
    val rawMasterAssetId: String? = null,
    val enhancedMasterAssetId: String? = null,
    val stage1RenderedAssetId: String? = null,
    val finalSrtPath: String? = null,
    val silenceEdgeEnabled: Boolean = false,
    val silenceThresholdDb: Float = -35f,
    val silenceMinDurationSec: Float = 0.28f,
    val silenceKeepGapSec: Float = 0.15f,
    val sttProviderOverride: String? = null,
    val sttLanguageCode: String = "my",
    val lastPlayheadSec: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "script_documents",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class ScriptDocumentEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val rawMarkdown: String,
    val fileName: String = "script.md",
    val scrollMode: String = ScriptScrollMode.MANUAL,
    val autoScrollSpeed: Float = 1.0f,
    val activeBlockIndex: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "script_blocks",
    foreignKeys = [
        ForeignKey(
            entity = ScriptDocumentEntity::class,
            parentColumns = ["id"],
            childColumns = ["scriptId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("scriptId"), Index("projectId")]
)
data class ScriptBlockEntity(
    @PrimaryKey val id: String,
    val scriptId: String,
    val projectId: String,
    val orderIndex: Int,
    val anchorKey: String,
    val displayText: String,
    val parsedCuesJson: String = "[]"
)

@Entity(
    tableName = "take_items",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class TakeItemEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val orderIndex: Int,
    val filePath: String,
    val durationSec: Double,
    val status: String = TakeStatus.SAVED_GREEN,
    val startAnchorId: String? = null,
    val endAnchorId: String? = null,
    val replacesTakeId: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "audio_assets",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class AudioAssetEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val role: String,
    val filePath: String,
    val originalFileName: String = "",
    val format: String = "wav",
    val sampleRate: Int = 48000,
    val bitDepth: Int = 16,
    val durationSec: Double = 0.0,
    val waveformCachePath: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cut_regions",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class CutRegionEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val assetRole: String = AudioAssetRole.RAW_MASTER,
    val startSec: Double,
    val endSec: Double,
    val source: String = CutRegionSource.MANUAL,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "lock_regions",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class LockRegionEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val assetRole: String = AudioAssetRole.RAW_MASTER,
    val startSec: Double,
    val endSec: Double,
    val label: String = "Pause Lock",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "transcript_cues",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("projectId")]
)
data class TranscriptCueEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val stage: String,
    val provider: String,
    val orderIndex: Int,
    val startSec: Double,
    val endSec: Double,
    val text: String,
    val isDeleted: Boolean = false
)
