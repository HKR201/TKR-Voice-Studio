package com.tkr.voicestudio.feature.hub

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.engine.script.DirectorScriptParser
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.engine.stt.SttCue
import com.tkr.voicestudio.core.engine.waveform.CutSkippingAudioPlayer
import com.tkr.voicestudio.core.engine.waveform.PlaybackState
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.ProjectEntity
import com.tkr.voicestudio.data.local.db.ProjectStatus
import com.tkr.voicestudio.data.local.db.ScriptBlockEntity
import com.tkr.voicestudio.data.local.db.TranscriptStage
import com.tkr.voicestudio.data.local.db.WorkspaceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class ProjectFilter(val label: String) {
    ALL("All"),
    DRAFT("Draft"),
    COMPLETED("Completed")
}

data class CompletedProjectAssets(
    val project: ProjectEntity,
    val rawMasterFile: File? = null,
    val enhancedMasterFile: File? = null,
    val hasSrt: Boolean = false,
    val previewRole: String = AudioAssetRole.ENHANCED_MASTER
)

data class HubUiState(
    val searchQuery: String = "",
    val filter: ProjectFilter = ProjectFilter.ALL,
    val projects: List<ProjectEntity> = emptyList(),
    val statusMessage: String? = null,
    val managingCompleted: CompletedProjectAssets? = null
)

class HubViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TkrVoiceStudioApp
    private val repo = app.projectRepository
    private val storage = app.storageManager

    private val previewPlayer = CutSkippingAudioPlayer(application)
    val previewPlaybackState: StateFlow<PlaybackState> = previewPlayer.state

    private val _searchQuery = MutableStateFlow("")
    private val _filter = MutableStateFlow(ProjectFilter.ALL)
    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _managingCompleted = MutableStateFlow<CompletedProjectAssets?>(null)

    val uiState: StateFlow<HubUiState> = combine(
        _searchQuery,
        _filter,
        repo.observeAllProjects(),
        _statusMessage,
        _managingCompleted
    ) { query, filter, allProjects, message, completedSheet ->
        val trimmed = query.trim()
        val filtered = allProjects.filter { project ->
            val matchesFilter = when (filter) {
                ProjectFilter.ALL -> true
                ProjectFilter.DRAFT -> project.status == ProjectStatus.DRAFT
                ProjectFilter.COMPLETED -> project.status == ProjectStatus.COMPLETED
            }
            val matchesQuery = trimmed.isEmpty() ||
                project.title.contains(trimmed, ignoreCase = true)
            matchesFilter && matchesQuery
        }
        HubUiState(
            searchQuery = query,
            filter = filter,
            projects = filtered,
            statusMessage = message,
            managingCompleted = completedSheet
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HubUiState()
    )

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setFilter(filter: ProjectFilter) {
        _filter.value = filter
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun readMarkdownFromUri(uri: Uri, onLoaded: (fileName: String, content: String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    ?: ""
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "script.md"
                name to text
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (name, content) ->
                    onLoaded(name, content)
                }.onFailure { err ->
                    _statusMessage.value = "Script ဖတ်မရပါ: ${err.message}"
                }
            }
        }
    }

    fun createNewProject(
        title: String,
        withScript: Boolean,
        rawMarkdown: String,
        scriptFileName: String,
        onCreated: (projectId: String) -> Unit
    ) {
        viewModelScope.launch {
            val cleanedMd = rawMarkdown.trim()
            val actuallyHasScript = withScript && cleanedMd.isNotEmpty()
            val project = repo.createProject(
                title = title,
                hasScript = actuallyHasScript,
                initialMode = WorkspaceMode.RECORDER
            )

            if (actuallyHasScript) {
                val parsed = DirectorScriptParser.parseMarkdown(cleanedMd)
                val entities = parsed.map { block ->
                    ScriptBlockEntity(
                        id = UUID.randomUUID().toString(),
                        scriptId = "",
                        projectId = project.id,
                        orderIndex = block.orderIndex,
                        anchorKey = block.anchorKey,
                        displayText = block.displayText,
                        parsedCuesJson = block.cuesJson
                    )
                }
                repo.saveParsedScript(
                    projectId = project.id,
                    rawMarkdown = cleanedMd,
                    fileName = scriptFileName.ifBlank { "script.md" },
                    blocks = entities
                )
            }
            onCreated(project.id)
        }
    }

    fun calculateReclaimableBytes(projectId: String, keepRawTakes: Boolean): Long {
        return storage.calculateReclaimableBytesOnComplete(projectId, keepRawTakes)
    }

    fun markProjectCompleted(projectId: String, keepRawTakes: Boolean) {
        viewModelScope.launch {
            val freedBytes = repo.markProjectCompleted(projectId, keepRawTakes)
            val mb = String.format(java.util.Locale.US, "%.1f MB", freedBytes / (1024.0 * 1024.0))
            _statusMessage.value = "Completed အဖြစ်သိမ်းပြီး ($mb ရှင်းလင်းပြီး)။"
        }
    }

    fun reopenAsDraft(projectId: String, onReopened: () -> Unit = {}) {
        viewModelScope.launch {
            closeCompletedManageSheet()
            repo.reopenProjectAsDraft(projectId)
            onReopened()
        }
    }

    fun renameProject(projectId: String, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            repo.projectDao.renameProject(projectId, cleaned)
            _statusMessage.value = "Project နာမည်ပြောင်းပြီးပါပြီ။"
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            if (_managingCompleted.value?.project?.id == projectId) {
                closeCompletedManageSheet()
            }
            repo.deleteProjectCompletely(projectId)
            _statusMessage.value = "Project ကို ဖျက်ပြီးပါပြီ။"
        }
    }

    // === COMPLETED PROJECT A/B MANAGE SHEET ===
    fun openCompletedManageSheet(project: ProjectEntity) {
        viewModelScope.launch {
            val rawFile = resolveAssetFile(project, AudioAssetRole.RAW_MASTER)
            val enhFile = resolveAssetFile(project, AudioAssetRole.ENHANCED_MASTER)
            val stage2Cues = repo.transcriptDao.getCues(project.id, TranscriptStage.STAGE2_FINAL)
            val hasSrt = stage2Cues.any { !it.isDeleted } ||
                (!project.finalSrtPath.isNullOrBlank() && File(project.finalSrtPath).exists())

            val initialRole = if (enhFile != null) AudioAssetRole.ENHANCED_MASTER else AudioAssetRole.RAW_MASTER
            val initialFile = if (initialRole == AudioAssetRole.ENHANCED_MASTER) enhFile else rawFile

            _managingCompleted.value = CompletedProjectAssets(
                project = project,
                rawMasterFile = rawFile,
                enhancedMasterFile = enhFile,
                hasSrt = hasSrt,
                previewRole = initialRole
            )

            previewPlayer.pause()
            if (initialFile != null && initialFile.exists()) {
                previewPlayer.loadFile(initialFile, initialPositionSec = 0.0, autoPlay = false)
            }
        }
    }

    fun switchCompletedPreviewRole(role: String) {
        val current = _managingCompleted.value ?: return
        val targetFile = when (role) {
            AudioAssetRole.ENHANCED_MASTER -> current.enhancedMasterFile
            else -> current.rawMasterFile
        } ?: return

        _managingCompleted.value = current.copy(previewRole = role)
        previewPlayer.swapAssetPreservingPosition(targetFile)
    }

    fun toggleCompletedPreviewPlay() {
        previewPlayer.togglePlayPause()
    }

    fun seekCompletedPreview(sec: Double) {
        previewPlayer.seekToSec(sec)
    }

    fun closeCompletedManageSheet() {
        previewPlayer.pause()
        _managingCompleted.value = null
    }

    fun exportCompletedAsset(projectId: String, role: String) {
        viewModelScope.launch {
            val project = repo.getProject(projectId) ?: return@launch
            val file = resolveAssetFile(project, role)
            if (file == null || !file.exists()) {
                _statusMessage.value = "Export လုပ်ရန် Audio ဖိုင် မရှိသေးပါ။"
                return@launch
            }
            val result = repo.exportAudioToDownloads(
                projectId = projectId,
                sourceFile = file,
                isRawExport = role == AudioAssetRole.RAW_MASTER
            )
            _statusMessage.value = if (result.success) {
                "Export ပြီး: ${result.displayPath}"
            } else {
                "Export မအောင်မြင်ပါ: ${result.errorMessage}"
            }
        }
    }

    fun exportCompletedSrt(projectId: String) {
        viewModelScope.launch {
            val project = repo.getProject(projectId) ?: return@launch
            val cues = repo.transcriptDao.getCues(projectId, TranscriptStage.STAGE2_FINAL)
                .filter { !it.isDeleted }

            val srtText = if (cues.isNotEmpty()) {
                SrtParserEngine.toSrtString(cues.map { SttCue(it.startSec, it.endSec, it.text) })
            } else {
                val savedPath = project.finalSrtPath
                if (!savedPath.isNullOrBlank() && File(savedPath).exists()) {
                    File(savedPath).readText(Charsets.UTF_8)
                } else {
                    ""
                }
            }

            if (srtText.isBlank()) {
                _statusMessage.value = "Export လုပ်ရန် SRT စာတန်းထိုး မရှိသေးပါ။"
                return@launch
            }

            val result = repo.exportSrtToDownloads(projectId, srtText)
            _statusMessage.value = if (result.success) {
                "Export ပြီး: ${result.displayPath}"
            } else {
                "SRT Export မအောင်မြင်ပါ: ${result.errorMessage}"
            }
        }
    }

    private suspend fun resolveAssetFile(project: ProjectEntity, role: String): File? {
        val assetId = when (role) {
            AudioAssetRole.ENHANCED_MASTER -> project.enhancedMasterAssetId
            else -> project.rawMasterAssetId
        }
        val asset = assetId?.let { repo.audioAssetDao.getAssetById(it) }
            ?: repo.audioAssetDao.getLatestAssetByRole(project.id, role)
        return asset?.filePath?.let { File(it) }?.takeIf { it.exists() }
    }

    override fun onCleared() {
        previewPlayer.release()
        super.onCleared()
    }
}
