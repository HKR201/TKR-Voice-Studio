package com.tkr.voicestudio.data.repository

import android.net.Uri
import com.tkr.voicestudio.data.local.StudioSettingsStore
import com.tkr.voicestudio.data.local.db.AudioAssetEntity
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.CutRegionEntity
import com.tkr.voicestudio.data.local.db.LockRegionEntity
import com.tkr.voicestudio.data.local.db.ProjectEntity
import com.tkr.voicestudio.data.local.db.ProjectStatus
import com.tkr.voicestudio.data.local.db.ScriptBlockEntity
import com.tkr.voicestudio.data.local.db.ScriptDocumentEntity
import com.tkr.voicestudio.data.local.db.TakeItemEntity
import com.tkr.voicestudio.data.local.db.TkrVoiceDatabase
import com.tkr.voicestudio.data.local.db.TranscriptCueEntity
import com.tkr.voicestudio.data.local.db.WorkspaceMode
import com.tkr.voicestudio.data.storage.ProjectStorageManager
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID

class ProjectRepository(
    private val db: TkrVoiceDatabase,
    private val storage: ProjectStorageManager,
    private val settingsStore: StudioSettingsStore
) {
    val projectDao = db.projectDao()
    val scriptDao = db.scriptDao()
    val takeDao = db.takeDao()
    val audioAssetDao = db.audioAssetDao()
    val regionDao = db.regionDao()
    val transcriptDao = db.transcriptDao()

    fun observeAllProjects(): Flow<List<ProjectEntity>> = projectDao.observeAllProjects()

    fun observeProject(projectId: String): Flow<ProjectEntity?> = projectDao.observeProject(projectId)

    suspend fun getProject(projectId: String): ProjectEntity? = projectDao.getProjectById(projectId)

    suspend fun createProject(
        title: String,
        hasScript: Boolean,
        initialMode: String = WorkspaceMode.RECORDER
    ): ProjectEntity {
        val settings = settingsStore.getSnapshot()
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        storage.getProjectDirs(id)

        val project = ProjectEntity(
            id = id,
            title = title.trim().ifEmpty { "Untitled Voice Project" },
            status = ProjectStatus.DRAFT,
            activeMode = initialMode,
            activeAssetRole = AudioAssetRole.RAW_MASTER,
            hasScript = hasScript,
            keepRawTakesOnComplete = settings.keepRawTakesByDefault,
            silenceThresholdDb = settings.defaultSilenceThresholdDb,
            silenceMinDurationSec = settings.defaultSilenceMinDurationSec,
            silenceKeepGapSec = settings.defaultSilenceKeepGapSec,
            sttLanguageCode = settings.defaultSttLanguage,
            createdAt = now,
            updatedAt = now
        )
        projectDao.upsertProject(project)
        return project
    }

    suspend fun saveParsedScript(
        projectId: String,
        rawMarkdown: String,
        fileName: String,
        blocks: List<ScriptBlockEntity>
    ) {
        val existing = scriptDao.getScriptDocument(projectId)
        val scriptId = existing?.id ?: UUID.randomUUID().toString()
        val doc = ScriptDocumentEntity(
            id = scriptId,
            projectId = projectId,
            rawMarkdown = rawMarkdown,
            fileName = fileName,
            scrollMode = existing?.scrollMode ?: "MANUAL",
            autoScrollSpeed = existing?.autoScrollSpeed ?: 1.0f,
            activeBlockIndex = existing?.activeBlockIndex ?: 0,
            updatedAt = System.currentTimeMillis()
        )
        val normalizedBlocks = blocks.mapIndexed { idx, block ->
            block.copy(scriptId = scriptId, projectId = projectId, orderIndex = idx)
        }
        scriptDao.replaceProjectScript(doc, normalizedBlocks)

        // Also mirror .md script file into project's /script directory for durability
        val dirs = storage.getProjectDirs(projectId)
        File(dirs.script, "director_script.md").writeText(rawMarkdown, Charsets.UTF_8)

        projectDao.getProjectById(projectId)?.let { project ->
            projectDao.updateProject(project.copy(hasScript = true, updatedAt = System.currentTimeMillis()))
        }
    }

    /**
     * Persistently copies an external audio file into /projects/{id}/masters/
     * and attaches it to either RAW_MASTER or ENHANCED_MASTER slot so it never disappears.
     */
    suspend fun importAudioIntoProjectSlot(
        projectId: String,
        uri: Uri,
        role: String,
        durationSec: Double = 0.0,
        sampleRate: Int = 48000,
        bitDepth: Int = 16
    ): Result<AudioAssetEntity> {
        val project = projectDao.getProjectById(projectId)
            ?: return Result.failure(IllegalStateException("Project not found"))

        val dirs = storage.getProjectDirs(projectId)
        val slotPrefix = when (role) {
            AudioAssetRole.ENHANCED_MASTER -> "${project.title}_EnhancedMaster"
            AudioAssetRole.STAGE1_RENDERED -> "${project.title}_Stage1Rendered"
            else -> "${project.title}_RawMaster"
        }

        val copyResult = storage.persistImportedUri(
            uri = uri,
            targetDir = dirs.masters,
            preferredBaseName = slotPrefix,
            fallbackExtension = "wav"
        )
        val copiedFile = copyResult.getOrElse { return Result.failure(it) }

        val asset = registerLocalAudioAsset(
            projectId = projectId,
            role = role,
            file = copiedFile,
            originalFileName = copiedFile.name,
            durationSec = durationSec,
            sampleRate = sampleRate,
            bitDepth = bitDepth
        )
        return Result.success(asset)
    }

    /**
     * Registers a locally generated WAV/MP3 asset (e.g., stitched RawMaster or rendered Stage1 audio)
     * into Room DB and updates the project's active asset pointer.
     */
    suspend fun registerLocalAudioAsset(
        projectId: String,
        role: String,
        file: File,
        originalFileName: String = file.name,
        durationSec: Double = 0.0,
        sampleRate: Int = 48000,
        bitDepth: Int = 16
    ): AudioAssetEntity {
        val assetId = UUID.randomUUID().toString()
        val ext = file.extension.lowercase().ifEmpty { "wav" }
        val asset = AudioAssetEntity(
            id = assetId,
            projectId = projectId,
            role = role,
            filePath = file.absolutePath,
            originalFileName = originalFileName,
            format = ext,
            sampleRate = sampleRate,
            bitDepth = bitDepth,
            durationSec = durationSec,
            createdAt = System.currentTimeMillis()
        )
        audioAssetDao.upsertAsset(asset)

        projectDao.getProjectById(projectId)?.let { project ->
            val updated = when (role) {
                AudioAssetRole.RAW_MASTER -> project.copy(
                    rawMasterAssetId = assetId,
                    activeAssetRole = AudioAssetRole.RAW_MASTER,
                    updatedAt = System.currentTimeMillis()
                )
                AudioAssetRole.ENHANCED_MASTER -> project.copy(
                    enhancedMasterAssetId = assetId,
                    activeAssetRole = AudioAssetRole.ENHANCED_MASTER,
                    updatedAt = System.currentTimeMillis()
                )
                AudioAssetRole.STAGE1_RENDERED -> project.copy(
                    stage1RenderedAssetId = assetId,
                    updatedAt = System.currentTimeMillis()
                )
                else -> project.copy(updatedAt = System.currentTimeMillis())
            }
            projectDao.updateProject(updated)
        }
        return asset
    }

    suspend fun getActiveAudioAsset(projectId: String): AudioAssetEntity? {
        val project = projectDao.getProjectById(projectId) ?: return null
        val preferredId = when (project.activeAssetRole) {
            AudioAssetRole.ENHANCED_MASTER -> project.enhancedMasterAssetId ?: project.rawMasterAssetId
            else -> project.rawMasterAssetId ?: project.enhancedMasterAssetId
        }
        val byId = preferredId?.let { audioAssetDao.getAssetById(it) }
        if (byId != null && File(byId.filePath).exists()) return byId

        return audioAssetDao.getLatestAssetByRole(projectId, project.activeAssetRole)
            ?.takeIf { File(it.filePath).exists() }
            ?: audioAssetDao.getLatestAssetByRole(projectId, AudioAssetRole.RAW_MASTER)
                ?.takeIf { File(it.filePath).exists() }
            ?: audioAssetDao.getLatestAssetByRole(projectId, AudioAssetRole.ENHANCED_MASTER)
                ?.takeIf { File(it.filePath).exists() }
    }

    suspend fun markProjectCompleted(projectId: String, keepRawTakes: Boolean): Long {
        val freedBytes = storage.cleanupOnComplete(projectId, keepRawTakes)
        projectDao.getProjectById(projectId)?.let { project ->
            projectDao.updateProject(
                project.copy(
                    status = ProjectStatus.COMPLETED,
                    keepRawTakesOnComplete = keepRawTakes,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        return freedBytes
    }

    suspend fun reopenProjectAsDraft(projectId: String) {
        projectDao.getProjectById(projectId)?.let { project ->
            projectDao.updateProject(
                project.copy(
                    status = ProjectStatus.DRAFT,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun deleteProjectCompletely(projectId: String) {
        projectDao.deleteProjectById(projectId)
        storage.deleteProjectDirectory(projectId)
    }

    /**
     * Exports Raw Master, Master Audio, or Final SRT to:
     * Download/TKR Voice Studio/<ProjectTitle><suffix>.<ext>
     */
    suspend fun exportAudioToDownloads(
        projectId: String,
        sourceFile: File,
        isRawExport: Boolean
    ): ProjectStorageManager.ExportResult {
        val project = projectDao.getProjectById(projectId)
            ?: return ProjectStorageManager.ExportResult(false, "", "", "Project not found")

        val ext = sourceFile.extension.lowercase().ifEmpty { "wav" }
        val mime = when (ext) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            else -> "audio/wav"
        }
        val suffix = if (isRawExport) "_RawMaster" else ""
        return storage.exportToPublicDownloads(
            sourceFile = sourceFile,
            projectTitle = project.title,
            suffix = suffix,
            extension = ext,
            mimeType = mime
        )
    }

    suspend fun exportSrtToDownloads(
        projectId: String,
        srtContent: String
    ): ProjectStorageManager.ExportResult {
        val project = projectDao.getProjectById(projectId)
            ?: return ProjectStorageManager.ExportResult(false, "", "", "Project not found")

        val result = storage.exportTextToPublicDownloads(
            content = srtContent,
            projectId = projectId,
            projectTitle = project.title,
            suffix = "",
            extension = "srt",
            mimeType = "application/x-subrip"
        )
        if (result.success) {
            val localSrt = File(
                storage.getProjectDirs(projectId).exports,
                "${storage.sanitizeProjectTitle(project.title)}.srt"
            )
            projectDao.updateProject(
                project.copy(
                    finalSrtPath = localSrt.absolutePath,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        return result
    }

    suspend fun saveTake(take: TakeItemEntity) = takeDao.upsertTake(take)
    suspend fun saveCutRegion(region: CutRegionEntity) = regionDao.upsertCutRegion(region)
    suspend fun saveLockRegion(region: LockRegionEntity) = regionDao.upsertLockRegion(region)
    suspend fun replaceTranscriptCues(projectId: String, stage: String, cues: List<TranscriptCueEntity>) {
        transcriptDao.replaceStageCues(projectId, stage, cues)
    }
}
