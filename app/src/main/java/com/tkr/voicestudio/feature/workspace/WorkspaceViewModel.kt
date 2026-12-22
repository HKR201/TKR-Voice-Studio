package com.tkr.voicestudio.feature.workspace

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.engine.audio.AudioTimeRange
import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import com.tkr.voicestudio.core.engine.recorder.PcmWavRecorderEngine
import com.tkr.voicestudio.core.engine.recorder.RecordedTakeResult
import com.tkr.voicestudio.core.engine.recorder.RecorderMeterState
import com.tkr.voicestudio.core.engine.script.DirectorScriptParser
import com.tkr.voicestudio.core.engine.stt.GeminiSttMode
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.engine.stt.SttCue
import com.tkr.voicestudio.core.engine.waveform.CutSkippingAudioPlayer
import com.tkr.voicestudio.core.engine.waveform.PlaybackState
import com.tkr.voicestudio.core.engine.waveform.WaveformPeakData
import com.tkr.voicestudio.core.service.AudioJobCoordinator
import com.tkr.voicestudio.core.ui.waveform.WaveformSelectionRange
import com.tkr.voicestudio.data.local.StudioSettings
import com.tkr.voicestudio.data.local.StudioSettingsStore
import com.tkr.voicestudio.data.local.db.AudioAssetEntity
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.CutRegionEntity
import com.tkr.voicestudio.data.local.db.CutRegionSource
import com.tkr.voicestudio.data.local.db.LockRegionEntity
import com.tkr.voicestudio.data.local.db.ProjectEntity
import com.tkr.voicestudio.data.local.db.ScriptBlockEntity
import com.tkr.voicestudio.data.local.db.ScriptDocumentEntity
import com.tkr.voicestudio.data.local.db.ScriptScrollMode
import com.tkr.voicestudio.data.local.db.TakeItemEntity
import com.tkr.voicestudio.data.local.db.TakeStatus
import com.tkr.voicestudio.data.local.db.TranscriptCueEntity
import com.tkr.voicestudio.data.local.db.TranscriptProvider
import com.tkr.voicestudio.data.local.db.TranscriptStage
import com.tkr.voicestudio.data.local.db.WorkspaceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

enum class RecorderTopView {
    SCRIPT,
    LIVE_METER,
    TAKES
}

data class RetakeState(
    val targetTake: TakeItemEntity,
    val startAnchorKey: String,
    val endAnchorKey: String
)

private sealed interface WorkspaceUndoEntry {
    data class Regions(
        val cuts: List<CutRegionEntity>,
        val locks: List<LockRegionEntity>
    ) : WorkspaceUndoEntry

    data class PunchInMaster(
        val role: String,
        val filePath: String,
        val originalFileName: String,
        val durationSec: Double,
        val sampleRate: Int,
        val bitDepth: Int,
        val cuts: List<CutRegionEntity>,
        val locks: List<LockRegionEntity>,
        val stage1Cues: List<TranscriptCueEntity>,
        val stage2Cues: List<TranscriptCueEntity>
    ) : WorkspaceUndoEntry
}

data class WorkspaceUiState(
    val project: ProjectEntity? = null,
    val settings: StudioSettings = StudioSettings(),
    val scriptDocument: ScriptDocumentEntity? = null,
    val scriptBlocks: List<ScriptBlockEntity> = emptyList(),
    val takes: List<TakeItemEntity> = emptyList(),
    val rawMasterAsset: AudioAssetEntity? = null,
    val enhancedMasterAsset: AudioAssetEntity? = null,
    val activeAudioAsset: AudioAssetEntity? = null,
    val cutRegions: List<CutRegionEntity> = emptyList(),
    val lockRegions: List<LockRegionEntity> = emptyList(),
    val stage1Cues: List<TranscriptCueEntity> = emptyList(),
    val stage2Cues: List<TranscriptCueEntity> = emptyList(),
    val recorderTopView: RecorderTopView = RecorderTopView.SCRIPT,
    val activeBlockIndex: Int = 0,
    val pendingTake: RecordedTakeResult? = null,
    val retakeState: RetakeState? = null,
    val previewingTakeId: String? = null,
    val waveformPeaks: WaveformPeakData? = null,
    val isLoadingPeaks: Boolean = false,
    val zoomDpPerSec: Float = 56f,
    val selectionRange: WaveformSelectionRange? = null,
    val selectedOverlayId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val statusMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceViewModel(
    application: Application,
    val projectId: String
) : AndroidViewModel(application) {

    private val app = application as TkrVoiceStudioApp
    private val repo = app.projectRepository
    private val storage = app.storageManager
    private val vault = app.secureVault
    private val settingsStore = app.settingsStore
    private val recorder = app.recorderEngine
    private val ffmpeg = app.ffmpegEngine
    private val peakEngine = app.waveformPeakEngine
    private val geminiStt = app.geminiSttEngine
    private val googleCloudStt = app.googleCloudSttEngine

    val audioRecorderEngine: PcmWavRecorderEngine get() = recorder
    val audioFfmpegEngine: FfmpegAudioEngine get() = ffmpeg
    val audioSettingsStore: StudioSettingsStore get() = settingsStore

    fun projectTempDir(): File = storage.getProjectDirs(projectId).temp.apply { mkdirs() }

    private val mainPlayer = CutSkippingAudioPlayer(application)
    private val takePreviewPlayer = CutSkippingAudioPlayer(application)

    val meterState: StateFlow<RecorderMeterState> = recorder.meterState
    val playbackState: StateFlow<PlaybackState> = mainPlayer.state
    val takePreviewPlaybackState: StateFlow<PlaybackState> = takePreviewPlayer.state

    private val _recorderTopView = MutableStateFlow(RecorderTopView.SCRIPT)
    private val _activeBlockIndex = MutableStateFlow(0)
    private val _pendingTake = MutableStateFlow<RecordedTakeResult?>(null)
    private val _retakeState = MutableStateFlow<RetakeState?>(null)
    private val _previewingTakeId = MutableStateFlow<String?>(null)

    private val _waveformPeaks = MutableStateFlow<WaveformPeakData?>(null)
    private val _isLoadingPeaks = MutableStateFlow(false)
    private val _zoomDpPerSec = MutableStateFlow(56f)
    private val _selectionRange = MutableStateFlow<WaveformSelectionRange?>(null)
    private val _selectedOverlayId = MutableStateFlow<String?>(null)
    private val _statusMessage = MutableStateFlow<String?>(null)

    private val undoStack = ArrayDeque<WorkspaceUndoEntry>()
    private val redoStack = ArrayDeque<WorkspaceUndoEntry>()
    private val _canUndo = MutableStateFlow(false)
    private val _canRedo = MutableStateFlow(false)

    private var initialTopViewSynced = false
    private var lastLoadedAudioPath: String = ""

    private val projectFlow = repo.observeProject(projectId)
    private val activeAssetRoleFlow = projectFlow
        .map { it?.activeAssetRole ?: AudioAssetRole.RAW_MASTER }
        .distinctUntilChanged()

    private val cutRegionsFlow = activeAssetRoleFlow.flatMapLatest { role ->
        repo.regionDao.observeCutRegions(projectId, role)
    }
    private val lockRegionsFlow = activeAssetRoleFlow.flatMapLatest { role ->
        repo.regionDao.observeLockRegions(projectId, role)
    }

    private data class CoreDbBundle(
        val project: ProjectEntity?,
        val settings: StudioSettings,
        val scriptDoc: ScriptDocumentEntity?,
        val scriptBlocks: List<ScriptBlockEntity>,
        val takes: List<TakeItemEntity>
    )

    private data class MediaDbBundle(
        val assets: List<AudioAssetEntity>,
        val cuts: List<CutRegionEntity>,
        val locks: List<LockRegionEntity>,
        val stage1Cues: List<TranscriptCueEntity>,
        val stage2Cues: List<TranscriptCueEntity>
    )

    private data class LocalEditorBundle(
        val recorderTopView: RecorderTopView,
        val activeBlockIndex: Int,
        val pendingTake: RecordedTakeResult?,
        val retakeState: RetakeState?,
        val previewingTakeId: String?
    )

    private data class WaveformUiBundle(
        val peaks: WaveformPeakData?,
        val loadingPeaks: Boolean,
        val zoomDpPerSec: Float,
        val selection: WaveformSelectionRange?,
        val selectedOverlayId: String?
    )

    private val coreDbFlow = combine(
        projectFlow,
        settingsStore.settingsFlow,
        repo.scriptDao.observeScriptDocument(projectId),
        repo.scriptDao.observeScriptBlocks(projectId),
        repo.takeDao.observeTakes(projectId)
    ) { project, settings, doc, blocks, takes ->
        CoreDbBundle(project, settings, doc, blocks, takes)
    }

    private val mediaDbFlow = combine(
        repo.audioAssetDao.observeAssets(projectId),
        cutRegionsFlow,
        lockRegionsFlow,
        repo.transcriptDao.observeCues(projectId, TranscriptStage.STAGE1_ROUGH),
        repo.transcriptDao.observeCues(projectId, TranscriptStage.STAGE2_FINAL)
    ) { assets, cuts, locks, s1, s2 ->
        MediaDbBundle(assets, cuts, locks, s1, s2)
    }

    private val localEditorFlow = combine(
        _recorderTopView,
        _activeBlockIndex,
        _pendingTake,
        _retakeState,
        _previewingTakeId
    ) { topView, blockIdx, pending, retake, previewId ->
        LocalEditorBundle(topView, blockIdx, pending, retake, previewId)
    }

    private val waveformUiFlow = combine(
        _waveformPeaks,
        _isLoadingPeaks,
        _zoomDpPerSec,
        _selectionRange,
        _selectedOverlayId
    ) { peaks, loading, zoom, sel, selOverlay ->
        WaveformUiBundle(peaks, loading, zoom, sel, selOverlay)
    }

    private val auxFlow = combine(_canUndo, _canRedo, _statusMessage) { u, r, msg ->
        Triple(u, r, msg)
    }

    val uiState: StateFlow<WorkspaceUiState> = combine(
        coreDbFlow,
        mediaDbFlow,
        localEditorFlow,
        waveformUiFlow,
        auxFlow
    ) { core, media, local, wave, aux ->
        val project = core.project
        val rawAsset = resolveAsset(project?.rawMasterAssetId, AudioAssetRole.RAW_MASTER, media.assets)
        val enhAsset = resolveAsset(project?.enhancedMasterAssetId, AudioAssetRole.ENHANCED_MASTER, media.assets)
        val activeAsset = when (project?.activeAssetRole) {
            AudioAssetRole.ENHANCED_MASTER -> enhAsset ?: rawAsset
            else -> rawAsset ?: enhAsset
        }

        WorkspaceUiState(
            project = project,
            settings = core.settings,
            scriptDocument = core.scriptDoc,
            scriptBlocks = core.scriptBlocks,
            takes = core.takes,
            rawMasterAsset = rawAsset,
            enhancedMasterAsset = enhAsset,
            activeAudioAsset = activeAsset,
            cutRegions = media.cuts,
            lockRegions = media.locks,
            stage1Cues = media.stage1Cues,
            stage2Cues = media.stage2Cues,
            recorderTopView = local.recorderTopView,
            activeBlockIndex = local.activeBlockIndex,
            pendingTake = local.pendingTake,
            retakeState = local.retakeState,
            previewingTakeId = local.previewingTakeId,
            waveformPeaks = wave.peaks,
            isLoadingPeaks = wave.loadingPeaks,
            zoomDpPerSec = wave.zoomDpPerSec,
            selectionRange = wave.selection,
            selectedOverlayId = wave.selectedOverlayId,
            canUndo = aux.first,
            canRedo = aux.second,
            statusMessage = aux.third
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = WorkspaceUiState()
    )

    init {
        viewModelScope.launch {
            combine(
                projectFlow,
                repo.scriptDao.observeScriptDocument(projectId),
                repo.scriptDao.observeScriptBlocks(projectId)
            ) { p, doc, blocks -> Triple(p, doc, blocks) }.collectLatest { (project, doc, blocks) ->
                if (!initialTopViewSynced && project != null) {
                    initialTopViewSynced = true
                    _recorderTopView.value = if (project.hasScript) {
                        RecorderTopView.SCRIPT
                    } else {
                        RecorderTopView.LIVE_METER
                    }
                    if (doc != null && blocks.isNotEmpty()) {
                        val savedIdx = doc.activeBlockIndex.coerceIn(0, blocks.lastIndex)
                        _activeBlockIndex.value = resolveNearestSpokenIndex(blocks, savedIdx)
                    }
                }
            }
        }

        viewModelScope.launch {
            uiState.map { Triple(it.activeAudioAsset, it.project?.lastPlayheadSec ?: 0.0, it.project?.activeMode) }
                .distinctUntilChanged { old, new -> old.first?.id == new.first?.id && old.first?.filePath == new.first?.filePath }
                .collectLatest { (asset, savedPlayhead, _) ->
                    if (asset == null) {
                        _waveformPeaks.value = null
                        lastLoadedAudioPath = ""
                        return@collectLatest
                    }
                    val file = File(asset.filePath)
                    if (!file.exists()) return@collectLatest

                    val isSwap = lastLoadedAudioPath.isNotEmpty() && lastLoadedAudioPath != file.absolutePath
                    lastLoadedAudioPath = file.absolutePath

                    if (isSwap) {
                        mainPlayer.swapAssetPreservingPosition(file)
                    } else {
                        mainPlayer.loadFile(file, initialPositionSec = savedPlayhead, autoPlay = false)
                    }
                    loadWaveformPeaksForAsset(asset)
                }
        }

        viewModelScope.launch {
            cutRegionsFlow.collectLatest { cuts ->
                mainPlayer.setCutRegions(cuts.map { AudioTimeRange(it.startSec, it.endSec) })
            }
        }

        viewModelScope.launch {
            takePreviewPlaybackState.collectLatest { st ->
                if (!st.isPlaying && _previewingTakeId.value != null && st.positionSec >= st.durationSec - 0.05 && st.durationSec > 0.0) {
                    _previewingTakeId.value = null
                }
            }
        }
    }

    fun isHeadingBlock(block: ScriptBlockEntity): Boolean {
        return block.parsedCuesJson.contains("\"HEADING\"")
    }

    private fun resolveNearestSpokenIndex(blocks: List<ScriptBlockEntity>, preferredIndex: Int): Int {
        if (blocks.isEmpty()) return 0
        val idx = preferredIndex.coerceIn(0, blocks.lastIndex)
        if (!isHeadingBlock(blocks[idx])) return idx
        for (i in (idx + 1)..blocks.lastIndex) {
            if (!isHeadingBlock(blocks[i])) return i
        }
        for (i in (idx - 1) downTo 0) {
            if (!isHeadingBlock(blocks[i])) return i
        }
        return idx
    }

    fun hasPrevSpokenBlock(blocks: List<ScriptBlockEntity>, currentIndex: Int): Boolean {
        if (blocks.isEmpty()) return false
        for (i in (currentIndex - 1) downTo 0) {
            if (!isHeadingBlock(blocks[i])) return true
        }
        return false
    }

    fun hasNextSpokenBlock(blocks: List<ScriptBlockEntity>, currentIndex: Int): Boolean {
        if (blocks.isEmpty()) return false
        for (i in (currentIndex + 1)..blocks.lastIndex) {
            if (!isHeadingBlock(blocks[i])) return true
        }
        return false
    }

    private fun resolveAsset(
        preferredId: String?,
        role: String,
        assets: List<AudioAssetEntity>
    ): AudioAssetEntity? {
        val byId = preferredId?.let { id -> assets.firstOrNull { it.id == id } }
        if (byId != null && File(byId.filePath).exists()) return byId
        return assets.firstOrNull { it.role == role && File(it.filePath).exists() }
    }

    private fun loadWaveformPeaksForAsset(asset: AudioAssetEntity) {
        viewModelScope.launch {
            val file = File(asset.filePath)
            if (!file.exists()) return@launch
            _isLoadingPeaks.value = true
            val dirs = storage.getProjectDirs(projectId)
            val cacheFile = asset.waveformCachePath?.let { File(it) }
                ?: File(dirs.waveformCache, "${asset.id}.peaks")

            val res = peakEngine.loadOrGeneratePeaks(file, cacheFile, dirs.temp)
            _isLoadingPeaks.value = false
            res.onSuccess { peaks ->
                _waveformPeaks.value = peaks
                if (asset.waveformCachePath != cacheFile.absolutePath) {
                    repo.audioAssetDao.updateWaveformCachePath(asset.id, cacheFile.absolutePath)
                }
            }.onFailure { err ->
                _statusMessage.value = "Waveform ဖတ်မရပါ: ${err.message}"
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun switchMode(mode: String) {
        viewModelScope.launch {
            if (meterState.value.isRecording) {
                _statusMessage.value = "အသံသွင်းနေဆဲဖြစ်ပါသည်။ Stop အရင်နှိပ်ပါ။"
                return@launch
            }
            persistCurrentPositions()
            mainPlayer.pause()
            takePreviewPlayer.pause()
            _previewingTakeId.value = null

            mainPlayer.setSkipCutsEnabled(mode == WorkspaceMode.STAGE1_AUDIO)
            repo.projectDao.updateActiveMode(projectId, mode)
        }
    }

    fun toggleRawEnhancedRole() {
        val st = uiState.value
        val project = st.project ?: return
        val hasRaw = st.rawMasterAsset != null
        val hasEnh = st.enhancedMasterAsset != null
        if (!hasRaw || !hasEnh) {
            _statusMessage.value = if (!hasEnh) {
                "Enhanced Master မရှိသေးပါ။ Stage 1 မှ Adobe Enhance audio ကို Attach လုပ်ပါ။"
            } else {
                "Raw Master မရှိသေးပါ။"
            }
            return
        }
        val nextRole = if (project.activeAssetRole == AudioAssetRole.ENHANCED_MASTER) {
            AudioAssetRole.RAW_MASTER
        } else {
            AudioAssetRole.ENHANCED_MASTER
        }
        viewModelScope.launch {
            undoStack.clear()
            redoStack.clear()
            updateUndoRedoFlags()
            repo.projectDao.updateActiveAssetRole(projectId, nextRole)
        }
    }

    fun persistCurrentPositions() {
        viewModelScope.launch {
            val pos = mainPlayer.state.value.positionSec
            repo.projectDao.updateLastPlayhead(projectId, pos)
            repo.scriptDao.updateActiveBlockIndex(projectId, _activeBlockIndex.value)
        }
    }

    fun setRecorderTopView(view: RecorderTopView) {
        _recorderTopView.value = view
    }

    fun setActiveBlockIndex(index: Int) {
        val blocks = uiState.value.scriptBlocks
        if (blocks.isEmpty()) return
        val target = resolveNearestSpokenIndex(blocks, index)
        _activeBlockIndex.value = target
        viewModelScope.launch {
            repo.scriptDao.updateActiveBlockIndex(projectId, target)
        }
    }

    fun jumpToPrevBlock() {
        val blocks = uiState.value.scriptBlocks
        if (blocks.isEmpty()) return
        for (i in (_activeBlockIndex.value - 1) downTo 0) {
            if (!isHeadingBlock(blocks[i])) {
                setActiveBlockIndex(i)
                return
            }
        }
    }

    fun jumpToNextBlock() {
        val blocks = uiState.value.scriptBlocks
        if (blocks.isEmpty()) return
        for (i in (_activeBlockIndex.value + 1)..blocks.lastIndex) {
            if (!isHeadingBlock(blocks[i])) {
                setActiveBlockIndex(i)
                return
            }
        }
    }

    fun jumpToAnchorKey(anchorKey: String?) {
        if (anchorKey.isNullOrBlank()) return
        val idx = uiState.value.scriptBlocks.indexOfFirst { it.anchorKey == anchorKey }
        if (idx >= 0) {
            setActiveBlockIndex(idx)
            _recorderTopView.value = RecorderTopView.SCRIPT
        }
    }

    fun toggleScriptScrollMode() {
        val doc = uiState.value.scriptDocument ?: return
        val next = if (doc.scrollMode == ScriptScrollMode.AUTO) ScriptScrollMode.MANUAL else ScriptScrollMode.AUTO
        viewModelScope.launch {
            repo.scriptDao.updateScrollSettings(projectId, next, doc.autoScrollSpeed)
        }
    }

    fun setAutoScrollSpeed(speed: Float) {
        val doc = uiState.value.scriptDocument ?: return
        viewModelScope.launch {
            repo.scriptDao.updateScrollSettings(projectId, doc.scrollMode, speed.coerceIn(0.4f, 3.0f))
        }
    }

    fun importOrReplaceMarkdownScript(rawMarkdown: String, fileName: String = "script.md") {
        val cleaned = rawMarkdown.trim()
        if (cleaned.isEmpty()) return
        viewModelScope.launch {
            val parsed = DirectorScriptParser.parseMarkdown(cleaned)
            val entities = parsed.map { block ->
                ScriptBlockEntity(
                    id = UUID.randomUUID().toString(),
                    scriptId = "",
                    projectId = projectId,
                    orderIndex = block.orderIndex,
                    anchorKey = block.anchorKey,
                    displayText = block.displayText,
                    parsedCuesJson = block.cuesJson
                )
            }
            repo.saveParsedScript(projectId, cleaned, fileName, entities)
            _activeBlockIndex.value = resolveNearestSpokenIndex(entities, 0)
            _recorderTopView.value = RecorderTopView.SCRIPT
            _statusMessage.value = "Director Script (${entities.size} blocks) ထည့်သွင်းပြီးပါပြီ။"
        }
    }

    fun readMarkdownUriAndSave(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() } ?: ""
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "script.md"
                name to text
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { (name, text) ->
                    importOrReplaceMarkdownScript(text, name)
                }.onFailure { err ->
                    _statusMessage.value = "Script ဖတ်မရပါ: ${err.message}"
                }
            }
        }
    }

    fun startRecordingTake() {
        if (meterState.value.isRecording) return
        if (_pendingTake.value != null) return
        viewModelScope.launch {
            mainPlayer.pause()
            takePreviewPlayer.pause()
            _previewingTakeId.value = null

            val settings = settingsStore.getSnapshot()
            val dirs = storage.getProjectDirs(projectId)
            val takeFile = File(dirs.takes, "take_${System.currentTimeMillis()}.wav")
            val res = recorder.startRecording(
                outputFile = takeFile,
                preferUnprocessed = settings.preferUnprocessedMic,
                requestedBitDepth = settings.recordingBitDepth,
                gainDb = settings.recordingGainDb
            )
            res.onFailure { err ->
                _statusMessage.value = err.message ?: "Recording စတင်မရပါ။"
            }
        }
    }

    fun stopRecordingTake() {
        if (!meterState.value.isRecording) return
        viewModelScope.launch {
            val res = recorder.stopRecording()
            res.onSuccess { recorded ->
                _pendingTake.value = recorded
                takePreviewPlayer.loadFile(recorded.file, initialPositionSec = 0.0, autoPlay = false)
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Recording သိမ်းမရပါ။"
            }
        }
    }

    fun togglePlayPendingTake() {
        val pending = _pendingTake.value ?: return
        if (!pending.file.exists()) return
        mainPlayer.pause()
        _previewingTakeId.value = null
        if (takePreviewPlayer.state.value.loadedFilePath != pending.file.absolutePath) {
            takePreviewPlayer.loadFile(pending.file, initialPositionSec = 0.0, autoPlay = true)
        } else {
            takePreviewPlayer.togglePlayPause()
        }
    }

    fun skipPendingTakeBy(deltaSec: Double) {
        val pending = _pendingTake.value ?: return
        if (!pending.file.exists()) return
        if (takePreviewPlayer.state.value.loadedFilePath != pending.file.absolutePath) {
            takePreviewPlayer.loadFile(pending.file, initialPositionSec = 0.0, autoPlay = false)
        }
        val cur = takePreviewPlayer.state.value.positionSec
        val dur = max(pending.durationSec, takePreviewPlayer.state.value.durationSec)
        val target = (cur + deltaSec).coerceIn(0.0, max(0.0, dur))
        takePreviewPlayer.seekToSec(target)
    }

    fun decidePendingTake(action: String) {
        val pending = _pendingTake.value ?: return
        takePreviewPlayer.pause()
        viewModelScope.launch {
            when (action) {
                "DELETE" -> {
                    withContext(Dispatchers.IO) { pending.file.delete() }
                    _pendingTake.value = null
                }
                TakeStatus.SAVED_GREEN, TakeStatus.MARKED_ORANGE -> {
                    val blocks = uiState.value.scriptBlocks
                    val currentAnchor = blocks.getOrNull(_activeBlockIndex.value)?.anchorKey
                    val retake = _retakeState.value

                    if (retake != null) {
                        if (action == TakeStatus.SAVED_GREEN) {
                            val replacement = TakeItemEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = projectId,
                                orderIndex = retake.targetTake.orderIndex,
                                filePath = pending.file.absolutePath,
                                durationSec = pending.durationSec,
                                status = TakeStatus.SAVED_GREEN,
                                startAnchorId = retake.startAnchorKey,
                                endAnchorId = retake.endAnchorKey,
                                replacesTakeId = retake.targetTake.id
                            )
                            repo.takeDao.deleteTakeById(retake.targetTake.id)
                            withContext(Dispatchers.IO) { File(retake.targetTake.filePath).delete() }
                            repo.saveTake(replacement)
                        } else {
                            val nextOrder = repo.takeDao.getNextOrderIndex(projectId)
                            val marked = TakeItemEntity(
                                id = UUID.randomUUID().toString(),
                                projectId = projectId,
                                orderIndex = nextOrder,
                                filePath = pending.file.absolutePath,
                                durationSec = pending.durationSec,
                                status = TakeStatus.MARKED_ORANGE,
                                startAnchorId = retake.startAnchorKey,
                                endAnchorId = retake.endAnchorKey,
                                replacesTakeId = retake.targetTake.id
                            )
                            repo.saveTake(marked)
                        }
                        _retakeState.value = null
                    } else {
                        val nextOrder = repo.takeDao.getNextOrderIndex(projectId)
                        val take = TakeItemEntity(
                            id = UUID.randomUUID().toString(),
                            projectId = projectId,
                            orderIndex = nextOrder,
                            filePath = pending.file.absolutePath,
                            durationSec = pending.durationSec,
                            status = action,
                            startAnchorId = currentAnchor,
                            endAnchorId = currentAnchor
                        )
                        repo.saveTake(take)
                    }
                    _pendingTake.value = null
                }
            }
        }
    }

    fun startRetakeForTake(take: TakeItemEntity) {
        val blocks = uiState.value.scriptBlocks
        val startAnchor = take.startAnchorId ?: blocks.getOrNull(_activeBlockIndex.value)?.anchorKey ?: "para_001"
        val endAnchor = take.endAnchorId ?: startAnchor
        val startIdx = blocks.indexOfFirst { it.anchorKey == startAnchor }
        if (startIdx >= 0) {
            _activeBlockIndex.value = resolveNearestSpokenIndex(blocks, startIdx)
        }
        _retakeState.value = RetakeState(
            targetTake = take,
            startAnchorKey = startAnchor,
            endAnchorKey = endAnchor
        )
        _recorderTopView.value = if (blocks.isNotEmpty()) RecorderTopView.SCRIPT else RecorderTopView.LIVE_METER
    }

    fun setRetakeEndAnchor(anchorKey: String) {
        val cur = _retakeState.value ?: return
        _retakeState.value = cur.copy(endAnchorKey = anchorKey)
    }

    fun cancelRetake() {
        _retakeState.value = null
    }

    fun toggleTakeStatus(take: TakeItemEntity) {
        val next = if (take.status == TakeStatus.SAVED_GREEN) {
            TakeStatus.MARKED_ORANGE
        } else {
            TakeStatus.SAVED_GREEN
        }
        viewModelScope.launch {
            repo.takeDao.updateTakeStatus(take.id, next)
        }
    }

    fun deleteTake(take: TakeItemEntity) {
        viewModelScope.launch {
            if (_previewingTakeId.value == take.id) {
                takePreviewPlayer.pause()
                _previewingTakeId.value = null
            }
            repo.takeDao.deleteTakeById(take.id)
            withContext(Dispatchers.IO) { File(take.filePath).delete() }
        }
    }

    fun togglePreviewTake(take: TakeItemEntity) {
        val file = File(take.filePath)
        if (!file.exists()) {
            _statusMessage.value = "Take အသံဖိုင် မရှိတော့ပါ။"
            return
        }
        if (_previewingTakeId.value == take.id && takePreviewPlayer.state.value.isPlaying) {
            takePreviewPlayer.pause()
            _previewingTakeId.value = null
        } else {
            mainPlayer.pause()
            _previewingTakeId.value = take.id
            takePreviewPlayer.loadFile(file, initialPositionSec = 0.0, autoPlay = true)
        }
    }

    fun stitchTakesToStage1(includeMarkedTakes: Boolean = false) {
        val st = uiState.value
        val project = st.project ?: return
        val selectedTakes = st.takes.filter { take ->
            val exists = File(take.filePath).exists()
            exists && (includeMarkedTakes || take.status == TakeStatus.SAVED_GREEN)
        }
        if (selectedTakes.isEmpty()) {
            _statusMessage.value = "Stitch လုပ်ရန် Saved Take မရှိသေးပါ။"
            return
        }

        val dirs = storage.getProjectDirs(projectId)
        val safeTitle = storage.sanitizeProjectTitle(project.title)
        val outRawMaster = File(dirs.masters, "${safeTitle}_RawMaster_${System.currentTimeMillis()}.wav")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Stitching ${selectedTakes.size} Takes",
            initialStatus = "Applying 15ms micro-crossfade...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.stitchTakesWithCrossfade(
                inputFiles = selectedTakes.map { File(it.filePath) },
                outputWavFile = outRawMaster,
                tempWorkDir = dirs.temp
            ) { p -> updateProgress(p, "Stitching Raw Master...") }

            if (res.success && outRawMaster.exists()) {
                val probe = ffmpeg.probeAudioInfo(outRawMaster.absolutePath)
                repo.registerLocalAudioAsset(
                    projectId = projectId,
                    role = AudioAssetRole.RAW_MASTER,
                    file = outRawMaster,
                    originalFileName = "${safeTitle}_RawMaster.wav",
                    durationSec = probe.durationSec,
                    sampleRate = probe.sampleRate,
                    bitDepth = 16
                )
                repo.projectDao.updateActiveMode(projectId, WorkspaceMode.STAGE1_AUDIO)
                withContext(Dispatchers.Main) {
                    mainPlayer.setSkipCutsEnabled(true)
                }
            } else {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Stitch မအောင်မြင်ပါ။"
                }
            }
        }
    }

    fun importExternalAudio(uri: Uri, targetRole: String) {
        viewModelScope.launch {
            val res = repo.importAudioIntoProjectSlot(projectId = projectId, uri = uri, role = targetRole)
            res.onSuccess { asset ->
                val probe = ffmpeg.probeAudioInfo(asset.filePath)
                if (probe.durationSec > 0.0) {
                    repo.audioAssetDao.upsertAsset(
                        asset.copy(durationSec = probe.durationSec, sampleRate = probe.sampleRate)
                    )
                }
                val label = if (targetRole == AudioAssetRole.ENHANCED_MASTER) "Enhanced Master" else "Raw Master"
                _statusMessage.value = "$label ထည့်သွင်းပြီးပါပြီ (${asset.originalFileName})"
            }.onFailure { err ->
                _statusMessage.value = "Audio import မအောင်မြင်ပါ: ${err.message}"
            }
        }
    }

    // === IN-PLACE PUNCH-IN REPLACE WITH AUTO TIME-SHIFT (CUTS / LOCKS / STAGE 1 & 2 SRT) ===
    fun commitPunchInReplace(
        replaceStartSec: Double,
        replaceEndSec: Double,
        replacementFile: File,
        replacementDurationSec: Double,
        matchLevel: Boolean,
        lightDenoise: Boolean
    ) {
        val st = uiState.value
        val project = st.project ?: run {
            runCatching { replacementFile.delete() }
            return
        }
        val activeAsset = st.activeAudioAsset ?: run {
            runCatching { replacementFile.delete() }
            return
        }
        val srcFile = File(activeAsset.filePath)
        if (!srcFile.exists()) {
            runCatching { replacementFile.delete() }
            return
        }

        val activeRole = if (activeAsset.role == AudioAssetRole.ENHANCED_MASTER) {
            AudioAssetRole.ENHANCED_MASTER
        } else {
            AudioAssetRole.RAW_MASTER
        }

        val dirs = storage.getProjectDirs(projectId)
        val safeTitle = storage.sanitizeProjectTitle(project.title)
        val roleSuffix = if (activeRole == AudioAssetRole.ENHANCED_MASTER) "Enhanced" else "RawMaster"
        val outFile = File(dirs.masters, "${safeTitle}_${roleSuffix}_pi_${System.currentTimeMillis()}.wav")

        val oldSnapshot = WorkspaceUndoEntry.PunchInMaster(
            role = activeRole,
            filePath = activeAsset.filePath,
            originalFileName = activeAsset.originalFileName,
            durationSec = activeAsset.durationSec,
            sampleRate = activeAsset.sampleRate,
            bitDepth = activeAsset.bitDepth,
            cuts = st.cutRegions,
            locks = st.lockRegions,
            stage1Cues = st.stage1Cues,
            stage2Cues = st.stage2Cues
        )

        mainPlayer.pause()

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Punch-in Replace (18ms Crossfade)",
            initialStatus = "Splicing & syncing timestamps...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            try {
                val oldDur = ffmpeg.probeDurationSec(srcFile.absolutePath)
                val res = ffmpeg.spliceReplaceSegment(
                    sourceAudio = srcFile,
                    replaceStartSec = replaceStartSec,
                    replaceEndSec = replaceEndSec,
                    replacementClip = replacementFile,
                    outputFile = outFile,
                    tempWorkDir = dirs.temp,
                    crossfadeSec = 0.018,
                    matchLevel = matchLevel,
                    lightDenoise = lightDenoise
                ) { p -> updateProgress(p * 0.85f, "Splicing replacement clip...") }

                if (res.success && outFile.exists()) {
                    val probe = ffmpeg.probeAudioInfo(outFile.absolutePath)
                    val delta = if (probe.durationSec > 0.0 && oldDur > 0.0) {
                        probe.durationSec - oldDur
                    } else {
                        replacementDurationSec - max(0.0, replaceEndSec - replaceStartSec)
                    }

                    val shiftedCuts = shiftCutRegions(oldSnapshot.cuts, replaceStartSec, replaceEndSec, delta)
                    val shiftedLocks = shiftLockRegions(oldSnapshot.locks, replaceStartSec, replaceEndSec, delta)
                    val shiftedStage1 = shiftTranscriptCues(oldSnapshot.stage1Cues, replaceStartSec, replaceEndSec, delta)
                    val shiftedStage2 = shiftTranscriptCues(oldSnapshot.stage2Cues, replaceStartSec, replaceEndSec, delta)

                    // Update undo stack before replacing DB pointers
                    withContext(Dispatchers.Main) {
                        undoStack.addLast(oldSnapshot)
                        if (undoStack.size > 30) undoStack.removeFirst()
                        redoStack.clear()
                        updateUndoRedoFlags()
                        mainPlayer.seekToSec(replaceStartSec)
                        _selectionRange.value = null
                    }

                    repo.projectDao.updateLastPlayhead(projectId, replaceStartSec)
                    repo.regionDao.replaceCutRegions(projectId, activeRole, shiftedCuts)

                    val existingLocks = repo.regionDao.getLockRegions(projectId, activeRole)
                    existingLocks.forEach { repo.regionDao.deleteLockRegionById(it.id) }
                    shiftedLocks.forEach { repo.regionDao.upsertLockRegion(it) }

                    if (oldSnapshot.stage1Cues.isNotEmpty()) {
                        repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE1_ROUGH, shiftedStage1)
                    }
                    if (oldSnapshot.stage2Cues.isNotEmpty()) {
                        repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, shiftedStage2)
                    }

                    repo.registerLocalAudioAsset(
                        projectId = projectId,
                        role = activeRole,
                        file = outFile,
                        originalFileName = activeAsset.originalFileName,
                        durationSec = probe.durationSec,
                        sampleRate = probe.sampleRate,
                        bitDepth = 16
                    )
                    updateProgress(1f, "Done")
                } else {
                    outFile.delete()
                    withContext(Dispatchers.Main) {
                        _statusMessage.value = "Punch-in Replace မအောင်မြင်ပါ။"
                    }
                }
            } finally {
                runCatching { if (replacementFile.exists()) replacementFile.delete() }
            }
        }
    }

    private fun shiftCutRegions(
        cuts: List<CutRegionEntity>,
        replaceStart: Double,
        replaceEnd: Double,
        delta: Double
    ): List<CutRegionEntity> {
        val out = mutableListOf<CutRegionEntity>()
        for (cut in cuts) {
            when {
                cut.endSec <= replaceStart + 0.01 -> out.add(cut)
                cut.startSec >= replaceEnd - 0.01 -> {
                    val ns = max(0.0, cut.startSec + delta)
                    val ne = max(ns + 0.04, cut.endSec + delta)
                    out.add(cut.copy(startSec = ns, endSec = ne))
                }
                cut.startSec >= replaceStart && cut.endSec <= replaceEnd -> Unit
                cut.startSec < replaceStart && cut.endSec <= replaceEnd -> {
                    if (replaceStart - cut.startSec >= 0.04) out.add(cut.copy(endSec = replaceStart))
                }
                cut.startSec >= replaceStart && cut.endSec > replaceEnd -> {
                    val repNewEnd = replaceEnd + delta
                    val ne = cut.endSec + delta
                    if (ne - repNewEnd >= 0.04) out.add(cut.copy(startSec = max(0.0, repNewEnd), endSec = max(0.04, ne)))
                }
                else -> {
                    if (replaceStart - cut.startSec >= 0.04) out.add(cut.copy(endSec = replaceStart))
                }
            }
        }
        return out.sortedBy { it.startSec }
    }

    private fun shiftLockRegions(
        locks: List<LockRegionEntity>,
        replaceStart: Double,
        replaceEnd: Double,
        delta: Double
    ): List<LockRegionEntity> {
        return locks.mapNotNull { lock ->
            when {
                lock.endSec <= replaceStart + 0.01 -> lock
                lock.startSec >= replaceEnd - 0.01 -> {
                    val ns = max(0.0, lock.startSec + delta)
                    lock.copy(startSec = ns, endSec = max(ns + 0.04, lock.endSec + delta))
                }
                lock.startSec >= replaceStart && lock.endSec <= replaceEnd -> null
                else -> {
                    val ne = max(lock.startSec + 0.04, lock.endSec + delta)
                    lock.copy(endSec = ne)
                }
            }
        }.sortedBy { it.startSec }
    }

    private fun shiftTranscriptCues(
        cues: List<TranscriptCueEntity>,
        replaceStart: Double,
        replaceEnd: Double,
        delta: Double
    ): List<TranscriptCueEntity> {
        return cues.map { cue ->
            when {
                cue.endSec <= replaceStart + 0.01 -> cue
                cue.startSec >= replaceEnd - 0.01 -> {
                    val ns = max(0.0, cue.startSec + delta)
                    cue.copy(startSec = ns, endSec = max(ns + 0.1, cue.endSec + delta))
                }
                cue.startSec < replaceStart && cue.endSec > replaceEnd -> {
                    cue.copy(endSec = max(cue.startSec + 0.1, cue.endSec + delta))
                }
                cue.startSec < replaceStart -> {
                    val repNewEnd = replaceEnd + delta
                    cue.copy(endSec = max(cue.startSec + 0.1, repNewEnd))
                }
                else -> {
                    val ne = max(cue.startSec + 0.1, cue.endSec + delta)
                    cue.copy(endSec = ne)
                }
            }
        }.sortedBy { it.startSec }.mapIndexed { idx, c -> c.copy(orderIndex = idx) }
    }

    fun scrubPlayhead(sec: Double) = mainPlayer.seekToSec(sec)
    fun toggleMainPlayPause() = mainPlayer.togglePlayPause()
    fun pauseMainPlayback() = mainPlayer.pause()

    fun pauseAllPlayback() {
        mainPlayer.pause()
        takePreviewPlayer.pause()
        _previewingTakeId.value = null
    }

    fun setZoom(dpPerSec: Float) {
        _zoomDpPerSec.value = dpPerSec.coerceIn(18f, 240f)
    }

    fun cycleZoomPreset() {
        val cur = _zoomDpPerSec.value
        _zoomDpPerSec.value = when {
            cur < 45f -> 64f
            cur < 105f -> 135f
            else -> 28f
        }
    }

    fun setSelectionRange(range: WaveformSelectionRange?) {
        _selectionRange.value = range
    }

    fun selectOverlay(overlayId: String?) {
        _selectedOverlayId.value = if (_selectedOverlayId.value == overlayId) null else overlayId
    }

    fun setSelectionInAtPlayhead() {
        val pos = playbackState.value.positionSec
        val dur = uiState.value.waveformPeaks?.durationSec ?: playbackState.value.durationSec
        val existingEnd = _selectionRange.value?.endSec
        val end = if (existingEnd != null && existingEnd > pos + 0.1) existingEnd else min(dur, pos + 2.0)
        _selectionRange.value = WaveformSelectionRange(pos, max(pos + 0.1, end))
    }

    fun setSelectionOutAtPlayhead() {
        val pos = playbackState.value.positionSec
        val existingStart = _selectionRange.value?.startSec
        val start = if (existingStart != null && existingStart < pos - 0.1) existingStart else max(0.0, pos - 2.0)
        _selectionRange.value = WaveformSelectionRange(start, max(start + 0.1, pos))
    }

    fun expandSelection(deltaStartSec: Double, deltaEndSec: Double) {
        val cur = _selectionRange.value ?: return
        val dur = uiState.value.waveformPeaks?.durationSec ?: playbackState.value.durationSec
        val newStart = (cur.startSec + deltaStartSec).coerceIn(0.0, max(0.0, cur.endSec - 0.1))
        val newEnd = (cur.endSec + deltaEndSec).coerceIn(min(dur, newStart + 0.1), max(dur, newStart + 0.1))
        _selectionRange.value = WaveformSelectionRange(newStart, newEnd)
    }

    fun jumpToSelectionBoundary(toEnd: Boolean) {
        val sel = _selectionRange.value ?: return
        scrubPlayhead(if (toEnd) sel.endSec else sel.startSec)
    }

    private fun pushRegionUndoSnapshot() {
        val st = uiState.value
        undoStack.addLast(WorkspaceUndoEntry.Regions(st.cutRegions, st.lockRegions))
        if (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
        updateUndoRedoFlags()
    }

    private fun updateUndoRedoFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    fun undoRegionEdit() {
        if (undoStack.isEmpty()) return
        val st = uiState.value
        val prev = undoStack.removeLast()
        when (prev) {
            is WorkspaceUndoEntry.Regions -> {
                val role = st.project?.activeAssetRole ?: AudioAssetRole.RAW_MASTER
                redoStack.addLast(WorkspaceUndoEntry.Regions(st.cutRegions, st.lockRegions))
                updateUndoRedoFlags()
                viewModelScope.launch {
                    repo.regionDao.replaceCutRegions(projectId, role, prev.cuts)
                    val existingLocks = repo.regionDao.getLockRegions(projectId, role)
                    existingLocks.forEach { repo.regionDao.deleteLockRegionById(it.id) }
                    prev.locks.forEach { repo.regionDao.upsertLockRegion(it) }
                }
            }
            is WorkspaceUndoEntry.PunchInMaster -> {
                val activeAsset = st.activeAudioAsset
                if (activeAsset != null) {
                    redoStack.addLast(
                        WorkspaceUndoEntry.PunchInMaster(
                            role = prev.role,
                            filePath = activeAsset.filePath,
                            originalFileName = activeAsset.originalFileName,
                            durationSec = activeAsset.durationSec,
                            sampleRate = activeAsset.sampleRate,
                            bitDepth = activeAsset.bitDepth,
                            cuts = st.cutRegions,
                            locks = st.lockRegions,
                            stage1Cues = st.stage1Cues,
                            stage2Cues = st.stage2Cues
                        )
                    )
                }
                updateUndoRedoFlags()
                restorePunchInSnapshot(prev)
            }
        }
    }

    fun redoRegionEdit() {
        if (redoStack.isEmpty()) return
        val st = uiState.value
        val next = redoStack.removeLast()
        when (next) {
            is WorkspaceUndoEntry.Regions -> {
                val role = st.project?.activeAssetRole ?: AudioAssetRole.RAW_MASTER
                undoStack.addLast(WorkspaceUndoEntry.Regions(st.cutRegions, st.lockRegions))
                updateUndoRedoFlags()
                viewModelScope.launch {
                    repo.regionDao.replaceCutRegions(projectId, role, next.cuts)
                    val existingLocks = repo.regionDao.getLockRegions(projectId, role)
                    existingLocks.forEach { repo.regionDao.deleteLockRegionById(it.id) }
                    next.locks.forEach { repo.regionDao.upsertLockRegion(it) }
                }
            }
            is WorkspaceUndoEntry.PunchInMaster -> {
                val activeAsset = st.activeAudioAsset
                if (activeAsset != null) {
                    undoStack.addLast(
                        WorkspaceUndoEntry.PunchInMaster(
                            role = next.role,
                            filePath = activeAsset.filePath,
                            originalFileName = activeAsset.originalFileName,
                            durationSec = activeAsset.durationSec,
                            sampleRate = activeAsset.sampleRate,
                            bitDepth = activeAsset.bitDepth,
                            cuts = st.cutRegions,
                            locks = st.lockRegions,
                            stage1Cues = st.stage1Cues,
                            stage2Cues = st.stage2Cues
                        )
                    )
                }
                updateUndoRedoFlags()
                restorePunchInSnapshot(next)
            }
        }
    }

    private fun restorePunchInSnapshot(snap: WorkspaceUndoEntry.PunchInMaster) {
        val file = File(snap.filePath)
        if (!file.exists()) return
        viewModelScope.launch {
            repo.regionDao.replaceCutRegions(projectId, snap.role, snap.cuts)
            val existingLocks = repo.regionDao.getLockRegions(projectId, snap.role)
            existingLocks.forEach { repo.regionDao.deleteLockRegionById(it.id) }
            snap.locks.forEach { repo.regionDao.upsertLockRegion(it) }

            repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE1_ROUGH, snap.stage1Cues)
            repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, snap.stage2Cues)

            repo.registerLocalAudioAsset(
                projectId = projectId,
                role = snap.role,
                file = file,
                originalFileName = snap.originalFileName,
                durationSec = snap.durationSec,
                sampleRate = snap.sampleRate,
                bitDepth = snap.bitDepth
            )
        }
    }

    fun addCutFromSelection() {
        val sel = _selectionRange.value ?: return
        if (sel.endSec <= sel.startSec + 0.04) return
        val role = uiState.value.project?.activeAssetRole ?: AudioAssetRole.RAW_MASTER
        pushRegionUndoSnapshot()
        viewModelScope.launch {
            repo.saveCutRegion(
                CutRegionEntity(
                    id = UUID.randomUUID().toString(),
                    projectId = projectId,
                    assetRole = role,
                    startSec = sel.startSec,
                    endSec = sel.endSec,
                    source = CutRegionSource.MANUAL
                )
            )
            _selectionRange.value = null
        }
    }

    fun addLockFromSelection() {
        val sel = _selectionRange.value ?: return
        if (sel.endSec <= sel.startSec + 0.04) return
        val role = uiState.value.project?.activeAssetRole ?: AudioAssetRole.RAW_MASTER
        pushRegionUndoSnapshot()
        viewModelScope.launch {
            repo.saveLockRegion(
                LockRegionEntity(
                    id = UUID.randomUUID().toString(),
                    projectId = projectId,
                    assetRole = role,
                    startSec = sel.startSec,
                    endSec = sel.endSec,
                    label = "Pause Lock"
                )
            )
            _selectionRange.value = null
        }
    }

    fun deleteSelectedOverlay() {
        val targetId = _selectedOverlayId.value ?: return
        val st = uiState.value
        val isCut = st.cutRegions.any { it.id == targetId }
        val isLock = st.lockRegions.any { it.id == targetId }
        if (!isCut && !isLock) return

        pushRegionUndoSnapshot()
        viewModelScope.launch {
            if (isCut) repo.regionDao.deleteCutRegionById(targetId)
            if (isLock) repo.regionDao.deleteLockRegionById(targetId)
            _selectedOverlayId.value = null
        }
    }

    fun cutTranscriptCueRange(cue: TranscriptCueEntity) {
        val role = uiState.value.project?.activeAssetRole ?: AudioAssetRole.RAW_MASTER
        pushRegionUndoSnapshot()
        viewModelScope.launch {
            repo.saveCutRegion(
                CutRegionEntity(
                    id = UUID.randomUUID().toString(),
                    projectId = projectId,
                    assetRole = role,
                    startSec = cue.startSec,
                    endSec = cue.endSec,
                    source = CutRegionSource.MANUAL
                )
            )
            repo.transcriptDao.upsertCue(cue.copy(isDeleted = true))
        }
    }

    fun restoreDeletedStage1Cue(cue: TranscriptCueEntity) {
        val st = uiState.value
        val overlapping = st.cutRegions.firstOrNull {
            it.startSec <= cue.startSec + 0.15 && it.endSec >= cue.endSec - 0.15
        }
        pushRegionUndoSnapshot()
        viewModelScope.launch {
            if (overlapping != null) {
                repo.regionDao.deleteCutRegionById(overlapping.id)
            }
            repo.transcriptDao.upsertCue(cue.copy(isDeleted = false))
        }
    }

    fun toggleSilenceEdgeTrim() {
        val project = uiState.value.project ?: return
        val nextEnabled = !project.silenceEdgeEnabled
        val role = project.activeAssetRole

        if (!nextEnabled) {
            pushRegionUndoSnapshot()
            viewModelScope.launch {
                repo.regionDao.deleteCutRegionsBySource(projectId, role, CutRegionSource.AUTO_SILENCE)
                repo.projectDao.updateSilenceConfig(
                    projectId,
                    enabled = false,
                    thresholdDb = project.silenceThresholdDb,
                    minDurSec = project.silenceMinDurationSec,
                    keepGapSec = project.silenceKeepGapSec
                )
            }
            return
        }

        val activeFile = uiState.value.activeAudioAsset?.filePath?.let { File(it) }
        if (activeFile == null || !activeFile.exists()) return

        pushRegionUndoSnapshot()
        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Silence-Edge Detect",
            initialStatus = "Analyzing pauses (${project.silenceThresholdDb.toInt()}dB)...",
            indeterminate = true,
            onCancelHook = { ffmpeg.cancelAll() }
        ) { _ ->
            val detectedRes = ffmpeg.detectSilences(
                audioFile = activeFile,
                thresholdDb = project.silenceThresholdDb,
                minDurationSec = project.silenceMinDurationSec
            )
            detectedRes.onSuccess { silences ->
                val locks = repo.regionDao.getLockRegions(projectId, role)
                    .map { AudioTimeRange(it.startSec, it.endSec) }
                val unlockedCuts = ffmpeg.computeUnlockedSilenceCuts(
                    detectedSilences = silences,
                    lockRegions = locks,
                    keepGapSec = project.silenceKeepGapSec.toDouble()
                )
                repo.regionDao.deleteCutRegionsBySource(projectId, role, CutRegionSource.AUTO_SILENCE)
                val entities = unlockedCuts.map {
                    CutRegionEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = projectId,
                        assetRole = role,
                        startSec = it.startSec,
                        endSec = it.endSec,
                        source = CutRegionSource.AUTO_SILENCE
                    )
                }
                if (entities.isNotEmpty()) {
                    repo.regionDao.upsertCutRegions(entities)
                }
                repo.projectDao.updateSilenceConfig(
                    projectId,
                    enabled = true,
                    thresholdDb = project.silenceThresholdDb,
                    minDurSec = project.silenceMinDurationSec,
                    keepGapSec = project.silenceKeepGapSec
                )
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    _statusMessage.value = err.message ?: "Silence detection မအောင်မြင်ပါ။"
                }
            }
        }
    }

    fun updateProjectSilenceSettings(thresholdDb: Float, minDurSec: Float, keepGapSec: Float) {
        val project = uiState.value.project ?: return
        viewModelScope.launch {
            repo.projectDao.updateSilenceConfig(
                projectId = projectId,
                enabled = project.silenceEdgeEnabled,
                thresholdDb = thresholdDb,
                minDurSec = minDurSec,
                keepGapSec = keepGapSec
            )
            if (project.silenceEdgeEnabled) {
                repo.projectDao.updateSilenceConfig(projectId, false, thresholdDb, minDurSec, keepGapSec)
                toggleSilenceEdgeTrim()
            }
        }
    }

    fun updateProjectSttSettings(providerOverride: String?, languageCode: String) {
        viewModelScope.launch {
            repo.projectDao.updateSttConfig(projectId, providerOverride, languageCode)
        }
    }

    // === GEMINI STT WITH 2-MIN AUTO-CHUNKING, COOLDOWN, FALLBACK & RESUME ===
    fun runStage1GeminiRoughStt() {
        val activeFile = uiState.value.activeAudioAsset?.filePath?.let { File(it) }
        if (activeFile == null || !activeFile.exists()) {
            _statusMessage.value = "Transcribe လုပ်ရန် Audio ဖိုင် မရှိသေးပါ။"
            return
        }
        val project = uiState.value.project ?: return
        val dirs = storage.getProjectDirs(projectId)

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Stage 1 Rough STT (Gemini)",
            initialStatus = "Preparing audio chunks...",
            indeterminate = true
        ) { updateProgress ->
            val apiKey = vault.getGeminiApiKey()
            val proxyUrl = vault.getGeminiProxyUrl()
            val settings = settingsStore.getSnapshot()
            val res = geminiStt.transcribeToCues(
                audioFile = activeFile,
                apiKey = apiKey,
                modelId = settings.geminiModel,
                proxyUrl = proxyUrl,
                languageCode = project.sttLanguageCode,
                mode = GeminiSttMode.STAGE1_ROUGH,
                tempDir = dirs.temp,
                fallbackModels = settings.cachedGeminiModels,
                targetChunkSec = 120.0,
                chunkCooldownMs = 4500L
            ) { status -> updateProgress(0.5f, status) }

            res.onSuccess { cues ->
                val entities = cues.mapIndexed { idx, c ->
                    TranscriptCueEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = projectId,
                        stage = TranscriptStage.STAGE1_ROUGH,
                        provider = TranscriptProvider.GEMINI,
                        orderIndex = idx,
                        startSec = c.startSec,
                        endSec = c.endSec,
                        text = c.text
                    )
                }
                repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE1_ROUGH, entities)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Stage 1 Rough Transcript (${entities.size} lines) ပြီးပါပြီ။"
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    _statusMessage.value = err.message ?: "Gemini STT မအောင်မြင်ပါ။"
                }
            }
        }
    }

    fun runStage2SrtGeneration() {
        val st = uiState.value
        val project = st.project ?: return
        val targetAsset = st.activeAudioAsset ?: st.enhancedMasterAsset ?: st.rawMasterAsset
        val audioFile = targetAsset?.filePath?.let { File(it) }
        if (audioFile == null || !audioFile.exists()) {
            _statusMessage.value = "SRT ထုတ်ရန် Master Audio မရှိသေးပါ။"
            return
        }

        val provider = project.sttProviderOverride ?: st.settings.defaultSttProvider
        val dirs = storage.getProjectDirs(projectId)

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = if (provider == StudioSettings.STT_PROVIDER_GOOGLE_CLOUD) {
                "Stage 2 SRT (Google Cloud STT)"
            } else {
                "Stage 2 SRT (Gemini)"
            },
            initialStatus = "Preparing audio chunks...",
            indeterminate = true
        ) { updateProgress ->
            val res = if (provider == StudioSettings.STT_PROVIDER_GOOGLE_CLOUD) {
                val gcKey = vault.getGoogleCloudSttKey()
                googleCloudStt.transcribeToCues(
                    audioFile = audioFile,
                    apiKey = gcKey,
                    languageCode = project.sttLanguageCode,
                    tempDir = dirs.temp
                ) { status -> updateProgress(0.5f, status) }
            } else {
                val gemKey = vault.getGeminiApiKey()
                val proxy = vault.getGeminiProxyUrl()
                val settings = settingsStore.getSnapshot()
                geminiStt.transcribeToCues(
                    audioFile = audioFile,
                    apiKey = gemKey,
                    modelId = settings.geminiModel,
                    proxyUrl = proxy,
                    languageCode = project.sttLanguageCode,
                    mode = GeminiSttMode.STAGE2_FINAL_SRT,
                    tempDir = dirs.temp,
                    fallbackModels = settings.cachedGeminiModels,
                    targetChunkSec = 120.0,
                    chunkCooldownMs = 4500L
                ) { status -> updateProgress(0.5f, status) }
            }

            res.onSuccess { cues ->
                val providerTag = if (provider == StudioSettings.STT_PROVIDER_GOOGLE_CLOUD) {
                    TranscriptProvider.GOOGLE_CLOUD
                } else {
                    TranscriptProvider.GEMINI
                }
                val entities = cues.mapIndexed { idx, c ->
                    TranscriptCueEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = projectId,
                        stage = TranscriptStage.STAGE2_FINAL,
                        provider = providerTag,
                        orderIndex = idx,
                        startSec = c.startSec,
                        endSec = c.endSec,
                        text = c.text
                    )
                }
                repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, entities)
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Stage 2 SRT (${entities.size} lines) ထုတ်ပြီးပါပြီ။"
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    _statusMessage.value = err.message ?: "Stage 2 STT မအောင်မြင်ပါ။"
                }
            }
        }
    }

    fun importSrtFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val textRes = runCatching {
                app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            }
            withContext(Dispatchers.Main) {
                textRes.onSuccess { raw -> importSrtFromText(raw) }
                    .onFailure { err -> _statusMessage.value = "SRT ဖတ်မရပါ: ${err.message}" }
            }
        }
    }

    fun importSrtFromText(rawSrt: String) {
        val parsed = SrtParserEngine.parseSrt(rawSrt)
        if (parsed.isEmpty()) {
            _statusMessage.value = "မှန်ကန်သော .srt format မတွေ့ပါ။"
            return
        }
        viewModelScope.launch {
            val entities = parsed.mapIndexed { idx, c ->
                TranscriptCueEntity(
                    id = UUID.randomUUID().toString(),
                    projectId = projectId,
                    stage = TranscriptStage.STAGE2_FINAL,
                    provider = TranscriptProvider.IMPORTED_SRT,
                    orderIndex = idx,
                    startSec = c.startSec,
                    endSec = c.endSec,
                    text = c.text
                )
            }
            repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, entities)
            _statusMessage.value = ".SRT (${entities.size} lines) ထည့်သွင်းပြီးပါပြီ။"
        }
    }

    fun updateStage2Cue(cue: TranscriptCueEntity, newText: String, newStart: Double, newEnd: Double) {
        val safeStart = max(0.0, newStart)
        val safeEnd = max(safeStart + 0.1, newEnd)
        viewModelScope.launch {
            repo.transcriptDao.upsertCue(cue.copy(text = newText, startSec = safeStart, endSec = safeEnd))
        }
    }

    fun nudgeStage2Cue(cue: TranscriptCueEntity, deltaStart: Double, deltaEnd: Double) {
        val safeStart = max(0.0, cue.startSec + deltaStart)
        val safeEnd = max(safeStart + 0.1, cue.endSec + deltaEnd)
        viewModelScope.launch {
            repo.transcriptDao.upsertCue(cue.copy(startSec = safeStart, endSec = safeEnd))
        }
    }

    fun splitStage2Cue(cue: TranscriptCueEntity) {
        val cues = uiState.value.stage2Cues
        val midTime = (cue.startSec + cue.endSec) / 2.0
        val words = cue.text.trim().split(Regex("""\s+"""))
        val (firstText, secondText) = if (words.size >= 2) {
            val mid = words.size / 2
            words.take(mid).joinToString(" ") to words.drop(mid).joinToString(" ")
        } else {
            val half = (cue.text.length / 2).coerceAtLeast(1)
            cue.text.take(half) to cue.text.drop(half).ifEmpty { cue.text }
        }

        val updated = buildList {
            for (item in cues) {
                if (item.id == cue.id) {
                    add(item.copy(endSec = max(item.startSec + 0.1, midTime), text = firstText))
                    add(
                        item.copy(
                            id = UUID.randomUUID().toString(),
                            startSec = midTime,
                            endSec = max(midTime + 0.1, item.endSec),
                            text = secondText
                        )
                    )
                } else {
                    add(item)
                }
            }
        }.mapIndexed { idx, item -> item.copy(orderIndex = idx) }

        viewModelScope.launch {
            repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, updated)
        }
    }

    fun mergeStage2CueWithNext(cue: TranscriptCueEntity) {
        val cues = uiState.value.stage2Cues
        val idx = cues.indexOfFirst { it.id == cue.id }
        if (idx < 0 || idx >= cues.lastIndex) return
        val next = cues[idx + 1]

        val merged = cue.copy(
            endSec = max(cue.endSec, next.endSec),
            text = "${cue.text.trim()} ${next.text.trim()}".trim()
        )
        val updated = cues.toMutableList().apply {
            this[idx] = merged
            removeAt(idx + 1)
        }.mapIndexed { i, item -> item.copy(orderIndex = i) }

        viewModelScope.launch {
            repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, updated)
        }
    }

    fun deleteStage2Cue(cueId: String) {
        viewModelScope.launch { repo.transcriptDao.deleteCueById(cueId) }
    }

    fun addStage2CueAtPlayhead() {
        val pos = playbackState.value.positionSec
        val existing = uiState.value.stage2Cues
        val newCue = TranscriptCueEntity(
            id = UUID.randomUUID().toString(),
            projectId = projectId,
            stage = TranscriptStage.STAGE2_FINAL,
            provider = TranscriptProvider.IMPORTED_SRT,
            orderIndex = existing.size,
            startSec = pos,
            endSec = pos + 2.5,
            text = "New subtitle line"
        )
        val reordered = (existing + newCue).sortedBy { it.startSec }.mapIndexed { idx, c -> c.copy(orderIndex = idx) }
        viewModelScope.launch {
            repo.replaceTranscriptCues(projectId, TranscriptStage.STAGE2_FINAL, reordered)
        }
    }

    fun renderAndExportStage1ForAdobeEnhance(exportAsMp3: Boolean = false) {
        val st = uiState.value
        val project = st.project ?: return
        val srcAsset = st.rawMasterAsset ?: st.activeAudioAsset
        val srcFile = srcAsset?.filePath?.let { File(it) }
        if (srcFile == null || !srcFile.exists()) {
            _statusMessage.value = "Render လုပ်ရန် Raw Audio မရှိသေးပါ။"
            return
        }

        val dirs = storage.getProjectDirs(projectId)
        val safeTitle = storage.sanitizeProjectTitle(project.title)
        val ext = if (exportAsMp3) "mp3" else "wav"
        val renderedOut = File(dirs.exports, "${safeTitle}_RawMaster.$ext")
        val cuts = st.cutRegions.map { AudioTimeRange(it.startSec, it.endSec) }

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Rendering Stage 1 Audio",
            initialStatus = "Applying cuts & 15ms crossfades...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.renderAudioExcludingCuts(
                sourceAudio = srcFile,
                cutRegions = cuts,
                outputFile = renderedOut,
                tempWorkDir = dirs.temp,
                exportAsMp3 = exportAsMp3
            ) { p -> updateProgress(p, "Rendering edited audio...") }

            if (res.success && renderedOut.exists()) {
                val probe = ffmpeg.probeAudioInfo(renderedOut.absolutePath)
                repo.registerLocalAudioAsset(
                    projectId = projectId,
                    role = AudioAssetRole.STAGE1_RENDERED,
                    file = renderedOut,
                    originalFileName = renderedOut.name,
                    durationSec = probe.durationSec,
                    sampleRate = probe.sampleRate,
                    bitDepth = 16
                )
                val dlRes = repo.exportAudioToDownloads(
                    projectId = projectId,
                    sourceFile = renderedOut,
                    isRawExport = true
                )
                withContext(Dispatchers.Main) {
                    _statusMessage.value = if (dlRes.success) {
                        "Export ပြီး: ${dlRes.displayPath}"
                    } else {
                        "Export မအောင်မြင်ပါ: ${dlRes.errorMessage}"
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Stage 1 Render မအောင်မြင်ပါ။"
                }
            }
        }
    }

    fun exportFinalMasterAudio(asMp3: Boolean) {
        val st = uiState.value
        val project = st.project ?: return
        val srcAsset = st.activeAudioAsset ?: st.enhancedMasterAsset ?: st.rawMasterAsset
        val srcFile = srcAsset?.filePath?.let { File(it) }
        if (srcFile == null || !srcFile.exists()) {
            _statusMessage.value = "Export လုပ်ရန် Master Audio မရှိသေးပါ။"
            return
        }

        val dirs = storage.getProjectDirs(projectId)
        val safeTitle = storage.sanitizeProjectTitle(project.title)
        val isRaw = srcAsset.role == AudioAssetRole.RAW_MASTER
        val cuts = if (isRaw) st.cutRegions.map { AudioTimeRange(it.startSec, it.endSec) } else emptyList()

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Exporting Final Audio",
            initialStatus = if (asMp3) "Encoding 192kbps MP3..." else "Preparing 48kHz WAV...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val outFile = File(dirs.exports, "$safeTitle.${if (asMp3) "mp3" else "wav"}")
            val ffRes = when {
                cuts.isNotEmpty() -> ffmpeg.renderAudioExcludingCuts(
                    sourceAudio = srcFile,
                    cutRegions = cuts,
                    outputFile = outFile,
                    tempWorkDir = dirs.temp,
                    exportAsMp3 = asMp3
                ) { p -> updateProgress(p, "Rendering audio...") }
                asMp3 -> ffmpeg.exportFinalMasterMp3(srcFile, outFile) { p ->
                    updateProgress(p, "Encoding 192k MP3...")
                }
                else -> ffmpeg.convertFormat(srcFile, outFile, "wav") { p ->
                    updateProgress(p, "Exporting WAV...")
                }
            }

            if (ffRes.success && outFile.exists()) {
                val dlRes = repo.exportAudioToDownloads(
                    projectId = projectId,
                    sourceFile = outFile,
                    isRawExport = isRaw
                )
                withContext(Dispatchers.Main) {
                    _statusMessage.value = if (dlRes.success) {
                        "Export ပြီး: ${dlRes.displayPath}"
                    } else {
                        "Export မအောင်မြင်ပါ: ${dlRes.errorMessage}"
                    }
                }
            } else {
                withContext(Dispatchers.Main) {
                    _statusMessage.value = "Audio Export မအောင်မြင်ပါ။"
                }
            }
        }
    }

    fun exportFinalSrt() {
        val cues = uiState.value.stage2Cues.filter { !it.isDeleted }
        if (cues.isEmpty()) {
            _statusMessage.value = "Export လုပ်ရန် SRT စာတန်းထိုး မရှိသေးပါ။"
            return
        }
        viewModelScope.launch {
            val srt = SrtParserEngine.toSrtString(cues.map { SttCue(it.startSec, it.endSec, it.text) })
            val res = repo.exportSrtToDownloads(projectId, srt)
            _statusMessage.value = if (res.success) {
                "SRT Export ပြီး: ${res.displayPath}"
            } else {
                "SRT Export မအောင်မြင်ပါ: ${res.errorMessage}"
            }
        }
    }

    override fun onCleared() {
        persistCurrentPositions()
        if (meterState.value.isRecording) {
            recorder.release()
        }
        mainPlayer.release()
        takePreviewPlayer.release()
        super.onCleared()
    }

    class Factory(
        private val application: Application,
        private val projectId: String
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return WorkspaceViewModel(application, projectId) as T
        }
    }
}
