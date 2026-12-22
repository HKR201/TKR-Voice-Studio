package com.tkr.voicestudio.feature.hub

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.engine.audio.AudioTimeRange
import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import com.tkr.voicestudio.core.engine.recorder.PcmWavRecorderEngine
import com.tkr.voicestudio.core.engine.waveform.CutSkippingAudioPlayer
import com.tkr.voicestudio.core.engine.waveform.PlaybackState
import com.tkr.voicestudio.core.engine.waveform.WaveformPeakData
import com.tkr.voicestudio.core.service.AudioJobCoordinator
import com.tkr.voicestudio.core.ui.waveform.WaveformSelectionRange
import com.tkr.voicestudio.data.local.StudioSettingsStore
import com.tkr.voicestudio.data.local.UtilityPersistentFiles
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.WorkspaceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

enum class UtilityToolId(val title: String, val subtitle: String) {
    AUDIO_EDITOR("Audio Editor (Full)", "Cut, Trim, Merge, Insert & Punch-in Replace"),
    FORMAT_CONVERT("Format Converter", "WAV ↔ MP3 (192k) ↔ M4A"),
    LOUDNESS_NORM("Loudness Normalizer", "-16 LUFS broadcast clarity + denoise"),
    VIDEO_TO_AUDIO("Video-to-Audio", "Extract 48kHz WAV track from video")
}

data class EditorCutItem(
    val id: String,
    val startSec: Double,
    val endSec: Double
)

private data class EditorUndoSnapshot(
    val filePath: String,
    val originalName: String,
    val cuts: List<EditorCutItem>
)

data class UtilitiesUiState(
    val persistentFiles: UtilityPersistentFiles = UtilityPersistentFiles(),
    val editorFilePath: String = "",
    val editorOriginalName: String = "",
    val editorPeaks: WaveformPeakData? = null,
    val isLoadingEditorPeaks: Boolean = false,
    val editorCuts: List<EditorCutItem> = emptyList(),
    val editorSelectedCutId: String? = null,
    val editorSelection: WaveformSelectionRange? = null,
    val editorZoomDpPerSec: Float = 52f,
    val canUndoEditor: Boolean = false,
    val canRedoEditor: Boolean = false,
    val lastOutputFile: File? = null,
    val lastOutputTool: UtilityToolId? = null,
    val statusMessage: String? = null
)

/**
 * Manages the consolidated Utilities Full Audio Editor + 3 Quick Creator Tools inside /utility_temp/.
 * Full Editor state persists to /utility_temp/editor_session/session.json so loaded audio, cuts,
 * zoom, and playhead survive navigation and app restarts.
 */
class UtilitiesViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val MAX_EDITOR_BACKUPS = 5
    }

    private val app = application as TkrVoiceStudioApp
    private val storage = app.storageManager
    private val settingsStore = app.settingsStore
    private val ffmpeg = app.ffmpegEngine
    private val peakEngine = app.waveformPeakEngine
    private val repo = app.projectRepository
    private val recorder = app.recorderEngine

    val audioRecorderEngine: PcmWavRecorderEngine get() = recorder
    val audioFfmpegEngine: FfmpegAudioEngine get() = ffmpeg
    val audioSettingsStore: StudioSettingsStore get() = settingsStore

    private val player = CutSkippingAudioPlayer(application)
    val playbackState: StateFlow<PlaybackState> = player.state

    private val _uiState = MutableStateFlow(UtilitiesUiState())
    val uiState: StateFlow<UtilitiesUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<EditorUndoSnapshot>()
    private val redoStack = ArrayDeque<EditorUndoSnapshot>()

    private fun editorSessionDir(): File =
        File(storage.utilityTempDir(), "editor_session").apply { mkdirs() }

    private fun editorBackupsDir(): File =
        File(editorSessionDir(), "backups").apply { mkdirs() }

    private fun editorTempDir(): File =
        File(editorSessionDir(), "tmp").apply { mkdirs() }

    fun getEditorTempDir(): File = editorTempDir()

    private fun sessionManifestFile(): File = File(editorSessionDir(), "session.json")

    init {
        restoreEditorSession()

        viewModelScope.launch {
            settingsStore.utilityFilesFlow.collectLatest { saved ->
                val verified = UtilityPersistentFiles(
                    quickCutPath = saved.quickCutPath.takeIf { it.isNotBlank() && File(it).exists() } ?: "",
                    mergePaths = saved.mergePaths.filter { it.isNotBlank() && File(it).exists() },
                    convertPath = saved.convertPath.takeIf { it.isNotBlank() && File(it).exists() } ?: "",
                    normalizePath = saved.normalizePath.takeIf { it.isNotBlank() && File(it).exists() } ?: "",
                    videoExtractPath = saved.videoExtractPath.takeIf { it.isNotBlank() && File(it).exists() } ?: ""
                )
                val curEditor = _uiState.value.editorFilePath
                val editorStillExists = curEditor.isNotBlank() && File(curEditor).exists()
                _uiState.value = _uiState.value.copy(
                    persistentFiles = verified,
                    editorFilePath = if (editorStillExists) curEditor else "",
                    editorOriginalName = if (editorStillExists) _uiState.value.editorOriginalName else "",
                    editorPeaks = if (editorStillExists) _uiState.value.editorPeaks else null,
                    editorCuts = if (editorStillExists) _uiState.value.editorCuts else emptyList(),
                    editorSelection = if (editorStillExists) _uiState.value.editorSelection else null
                )
                if (!editorStillExists && curEditor.isNotBlank()) {
                    undoStack.clear()
                    redoStack.clear()
                    syncUndoFlags()
                    player.pause()
                }
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.value = _uiState.value.copy(statusMessage = null)
    }

    // === SESSION PERSISTENCE ===
    private fun restoreEditorSession() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val manifest = sessionManifestFile()
                if (!manifest.exists()) return@withContext null
                runCatching {
                    val obj = JSONObject(manifest.readText())
                    val path = obj.optString("filePath", "")
                    if (path.isBlank() || !File(path).exists()) return@runCatching null
                    val name = obj.optString("originalName", File(path).name)
                    val playhead = obj.optDouble("playheadSec", 0.0)
                    val zoom = obj.optDouble("zoomDpPerSec", 52.0).toFloat().coerceIn(18f, 240f)
                    val cutsArr = obj.optJSONArray("cuts") ?: JSONArray()
                    val cuts = buildList {
                        for (i in 0 until cutsArr.length()) {
                            val c = cutsArr.optJSONObject(i) ?: continue
                            add(
                                EditorCutItem(
                                    id = c.optString("id", UUID.randomUUID().toString()),
                                    startSec = c.optDouble("start", 0.0),
                                    endSec = c.optDouble("end", 0.0)
                                )
                            )
                        }
                    }.filter { it.endSec > it.startSec + 0.02 }
                    Triple(Pair(path, name), Triple(playhead, zoom, cuts), true)
                }.getOrNull()
            } ?: return@launch

            val (path, name) = loaded.first
            val (playhead, zoom, cuts) = loaded.second
            _uiState.value = _uiState.value.copy(
                editorFilePath = path,
                editorOriginalName = name,
                editorCuts = cuts,
                editorZoomDpPerSec = zoom
            )
            player.setSkipCutsEnabled(true)
            player.setCutRegions(cuts.map { AudioTimeRange(it.startSec, it.endSec) })
            loadEditorFile(File(path), initialPlayheadSec = playhead, autoPlay = false)
        }
    }

    private fun saveEditorSession() {
        val st = _uiState.value
        val pos = playbackState.value.positionSec
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val manifest = sessionManifestFile()
                if (st.editorFilePath.isBlank()) {
                    if (manifest.exists()) manifest.delete()
                    return@runCatching
                }
                val cutsArr = JSONArray()
                st.editorCuts.forEach { c ->
                    cutsArr.put(
                        JSONObject()
                            .put("id", c.id)
                            .put("start", c.startSec)
                            .put("end", c.endSec)
                    )
                }
                val obj = JSONObject()
                    .put("filePath", st.editorFilePath)
                    .put("originalName", st.editorOriginalName)
                    .put("playheadSec", pos)
                    .put("zoomDpPerSec", st.editorZoomDpPerSec.toDouble())
                    .put("cuts", cutsArr)
                manifest.writeText(obj.toString())
            }
        }
    }

    // === FILE IMPORTING ===
    fun importFileForTool(tool: UtilityToolId, uri: Uri) {
        viewModelScope.launch {
            val fallbackExt = if (tool == UtilityToolId.VIDEO_TO_AUDIO) "mp4" else "wav"
            val targetDir = if (tool == UtilityToolId.AUDIO_EDITOR) editorSessionDir() else storage.utilityTempDir()
            val result = storage.persistImportedUri(
                uri = uri,
                targetDir = targetDir,
                fallbackExtension = fallbackExt
            )
            result.onSuccess { copied ->
                when (tool) {
                    UtilityToolId.AUDIO_EDITOR -> {
                        undoStack.clear()
                        redoStack.clear()
                        syncUndoFlags()
                        settingsStore.setUtilityQuickCutPath(copied.absolutePath)
                        _uiState.value = _uiState.value.copy(
                            editorFilePath = copied.absolutePath,
                            editorOriginalName = copied.name,
                            editorCuts = emptyList(),
                            editorSelectedCutId = null,
                            editorSelection = null
                        )
                        player.setCutRegions(emptyList())
                        loadEditorFile(copied, initialPlayheadSec = 0.0, autoPlay = false)
                        saveEditorSession()
                    }
                    UtilityToolId.FORMAT_CONVERT -> settingsStore.setUtilityConvertPath(copied.absolutePath)
                    UtilityToolId.LOUDNESS_NORM -> settingsStore.setUtilityNormalizePath(copied.absolutePath)
                    UtilityToolId.VIDEO_TO_AUDIO -> settingsStore.setUtilityVideoExtractPath(copied.absolutePath)
                }
                _uiState.value = _uiState.value.copy(statusMessage = "Loaded: ${copied.name}")
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(statusMessage = "Import မအောင်မြင်ပါ: ${err.message}")
            }
        }
    }

    fun clearToolFile(tool: UtilityToolId) {
        viewModelScope.launch {
            when (tool) {
                UtilityToolId.AUDIO_EDITOR -> {
                    player.pause()
                    player.setCutRegions(emptyList())
                    undoStack.clear()
                    redoStack.clear()
                    syncUndoFlags()
                    settingsStore.setUtilityQuickCutPath("")
                    withContext(Dispatchers.IO) {
                        sessionManifestFile().delete()
                    }
                    _uiState.value = _uiState.value.copy(
                        editorFilePath = "",
                        editorOriginalName = "",
                        editorPeaks = null,
                        editorCuts = emptyList(),
                        editorSelectedCutId = null,
                        editorSelection = null
                    )
                }
                UtilityToolId.FORMAT_CONVERT -> settingsStore.setUtilityConvertPath("")
                UtilityToolId.LOUDNESS_NORM -> settingsStore.setUtilityNormalizePath("")
                UtilityToolId.VIDEO_TO_AUDIO -> settingsStore.setUtilityVideoExtractPath("")
            }
        }
    }

    private fun loadEditorFile(file: File, initialPlayheadSec: Double, autoPlay: Boolean) {
        viewModelScope.launch {
            if (!file.exists()) return@launch
            player.setSkipCutsEnabled(true)
            player.loadFile(file, initialPositionSec = initialPlayheadSec, autoPlay = autoPlay)
            _uiState.value = _uiState.value.copy(isLoadingEditorPeaks = true)
            val cacheFile = File(editorTempDir(), "${file.nameWithoutExtension}_${file.length()}.peaks")
            val peakRes = peakEngine.loadOrGeneratePeaks(file, cacheFile, editorTempDir())
            _uiState.value = _uiState.value.copy(
                isLoadingEditorPeaks = false,
                editorPeaks = peakRes.getOrNull()
            )
            if (peakRes.isFailure) {
                _uiState.value = _uiState.value.copy(
                    statusMessage = "Waveform ဖတ်မရပါ: ${peakRes.exceptionOrNull()?.message}"
                )
            }
        }
    }

    // === PLAYBACK & WAVEFORM CONTROLS (keeps pauseQuickCutPlayer() for StudioRootScreen compatibility) ===
    fun scrubEditor(sec: Double) {
        player.seekToSec(sec)
    }

    fun toggleEditorPlay() = player.togglePlayPause()

    fun pauseEditorPlayback() {
        player.pause()
        saveEditorSession()
    }

    fun pauseQuickCutPlayer() = pauseEditorPlayback()

    fun setEditorZoom(dpPerSec: Float) {
        _uiState.value = _uiState.value.copy(editorZoomDpPerSec = dpPerSec.coerceIn(18f, 240f))
    }

    fun cycleEditorZoomPreset() {
        val cur = _uiState.value.editorZoomDpPerSec
        val next = when {
            cur < 45f -> 64f
            cur < 105f -> 135f
            else -> 28f
        }
        setEditorZoom(next)
    }

    fun setEditorSelection(range: WaveformSelectionRange?) {
        _uiState.value = _uiState.value.copy(editorSelection = range)
    }

    fun selectEditorCut(cutId: String?) {
        val cur = _uiState.value.editorSelectedCutId
        _uiState.value = _uiState.value.copy(editorSelectedCutId = if (cur == cutId) null else cutId)
    }

    fun setEditorInAtPlayhead() {
        val pos = playbackState.value.positionSec
        val dur = _uiState.value.editorPeaks?.durationSec ?: playbackState.value.durationSec
        val existingEnd = _uiState.value.editorSelection?.endSec
        val end = if (existingEnd != null && existingEnd > pos + 0.1) existingEnd else min(dur, pos + 2.0)
        _uiState.value = _uiState.value.copy(editorSelection = WaveformSelectionRange(pos, max(pos + 0.1, end)))
    }

    fun setEditorOutAtPlayhead() {
        val pos = playbackState.value.positionSec
        val existingStart = _uiState.value.editorSelection?.startSec
        val start = if (existingStart != null && existingStart < pos - 0.1) existingStart else max(0.0, pos - 2.0)
        _uiState.value = _uiState.value.copy(editorSelection = WaveformSelectionRange(start, max(start + 0.1, pos)))
    }

    fun expandEditorSelection(deltaStartSec: Double, deltaEndSec: Double) {
        val cur = _uiState.value.editorSelection ?: return
        val dur = _uiState.value.editorPeaks?.durationSec ?: playbackState.value.durationSec
        val newStart = (cur.startSec + deltaStartSec).coerceIn(0.0, max(0.0, cur.endSec - 0.1))
        val newEnd = (cur.endSec + deltaEndSec).coerceIn(min(dur, newStart + 0.1), max(dur, newStart + 0.1))
        _uiState.value = _uiState.value.copy(editorSelection = WaveformSelectionRange(newStart, newEnd))
    }

    fun jumpToEditorSelectionBoundary(toEnd: Boolean) {
        val sel = _uiState.value.editorSelection ?: return
        scrubEditor(if (toEnd) sel.endSec else sel.startSec)
    }

    // === BOUNDED UNDO / REDO (max 5 audio backups) ===
    private fun pushUndoSnapshot() {
        val st = _uiState.value
        if (st.editorFilePath.isBlank()) return
        undoStack.addLast(
            EditorUndoSnapshot(
                filePath = st.editorFilePath,
                originalName = st.editorOriginalName,
                cuts = st.editorCuts
            )
        )
        redoStack.clear()
        trimUndoStack()
        syncUndoFlags()
    }

    private fun trimUndoStack() {
        while (undoStack.size > MAX_EDITOR_BACKUPS) {
            val evicted = undoStack.removeFirst()
            cleanupOrphanedBackup(evicted.filePath)
        }
    }

    private fun cleanupOrphanedBackup(path: String) {
        if (path.isBlank()) return
        val cur = _uiState.value.editorFilePath
        if (path == cur) return
        if (undoStack.any { it.filePath == path } || redoStack.any { it.filePath == path }) return
        val backupsPath = editorBackupsDir().absolutePath
        if (path.startsWith(backupsPath)) {
            runCatching { File(path).delete() }
        }
    }

    private fun syncUndoFlags() {
        _uiState.value = _uiState.value.copy(
            canUndoEditor = undoStack.isNotEmpty(),
            canRedoEditor = redoStack.isNotEmpty()
        )
    }

    fun undoEditor() {
        if (undoStack.isEmpty()) return
        val cur = _uiState.value
        val prev = undoStack.removeLast()
        if (!File(prev.filePath).exists()) {
            syncUndoFlags()
            return
        }
        redoStack.addLast(EditorUndoSnapshot(cur.editorFilePath, cur.editorOriginalName, cur.editorCuts))
        applyEditorSnapshot(prev)
    }

    fun redoEditor() {
        if (redoStack.isEmpty()) return
        val cur = _uiState.value
        val next = redoStack.removeLast()
        if (!File(next.filePath).exists()) {
            syncUndoFlags()
            return
        }
        undoStack.addLast(EditorUndoSnapshot(cur.editorFilePath, cur.editorOriginalName, cur.editorCuts))
        applyEditorSnapshot(next)
    }

    private fun applyEditorSnapshot(snap: EditorUndoSnapshot) {
        val prevPath = _uiState.value.editorFilePath
        _uiState.value = _uiState.value.copy(
            editorFilePath = snap.filePath,
            editorOriginalName = snap.originalName,
            editorCuts = snap.cuts,
            editorSelectedCutId = null,
            editorSelection = null
        )
        syncUndoFlags()
        player.setCutRegions(snap.cuts.map { AudioTimeRange(it.startSec, it.endSec) })
        if (prevPath != snap.filePath) {
            viewModelScope.launch { settingsStore.setUtilityQuickCutPath(snap.filePath) }
            loadEditorFile(File(snap.filePath), initialPlayheadSec = playbackState.value.positionSec, autoPlay = false)
        }
        saveEditorSession()
    }

    // === NON-DESTRUCTIVE CUTS ===
    fun addEditorCutFromSelection() {
        val sel = _uiState.value.editorSelection ?: return
        if (sel.endSec <= sel.startSec + 0.04) return
        pushUndoSnapshot()
        val updated = (_uiState.value.editorCuts + EditorCutItem(
            id = UUID.randomUUID().toString(),
            startSec = sel.startSec,
            endSec = sel.endSec
        )).sortedBy { it.startSec }
        _uiState.value = _uiState.value.copy(
            editorCuts = updated,
            editorSelection = null,
            editorSelectedCutId = null
        )
        player.setCutRegions(updated.map { AudioTimeRange(it.startSec, it.endSec) })
        saveEditorSession()
    }

    fun deleteSelectedEditorCut() {
        val targetId = _uiState.value.editorSelectedCutId ?: return
        if (_uiState.value.editorCuts.none { it.id == targetId }) return
        pushUndoSnapshot()
        val updated = _uiState.value.editorCuts.filterNot { it.id == targetId }
        _uiState.value = _uiState.value.copy(
            editorCuts = updated,
            editorSelectedCutId = null
        )
        player.setCutRegions(updated.map { AudioTimeRange(it.startSec, it.endSec) })
        saveEditorSession()
    }

    // === DESTRUCTIVE AUDIO EDITS (BACKED UP IN BOUNDED UNDO STACK) ===
    fun trimEditorToSelection() {
        val srcPath = _uiState.value.editorFilePath
        val sel = _uiState.value.editorSelection
        if (srcPath.isBlank() || sel == null || sel.endSec <= sel.startSec + 0.05) {
            _uiState.value = _uiState.value.copy(statusMessage = "Trim လုပ်ရန် In/Out အပိုင်းကို အရင်ရွေးပေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val outFile = File(editorBackupsDir(), "ed_trim_${System.currentTimeMillis()}.wav")
        val origName = _uiState.value.editorOriginalName
        pauseEditorPlayback()
        pushUndoSnapshot()

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Trimming to Selection",
            initialStatus = "Extracting selected range...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.quickTrim(srcFile, outFile, sel.startSec, sel.endSec) { p ->
                updateProgress(p, "Trimming audio...")
            }
            withContext(Dispatchers.Main) {
                if (res.success && outFile.exists()) {
                    settingsStore.setUtilityQuickCutPath(outFile.absolutePath)
                    _uiState.value = _uiState.value.copy(
                        editorFilePath = outFile.absolutePath,
                        editorOriginalName = origName,
                        editorCuts = emptyList(),
                        editorSelectedCutId = null,
                        editorSelection = null,
                        statusMessage = "Trim ပြီးပါပြီ (Undo ပြန်လှန်နိုင်သည်)။"
                    )
                    player.setCutRegions(emptyList())
                    loadEditorFile(outFile, initialPlayheadSec = 0.0, autoPlay = false)
                    saveEditorSession()
                } else {
                    outFile.delete()
                    if (undoStack.isNotEmpty()) undoStack.removeLast()
                    syncUndoFlags()
                    _uiState.value = _uiState.value.copy(statusMessage = "Trim မအောင်မြင်ပါ။")
                }
            }
        }
    }

    fun appendOrInsertClip(uri: Uri, insertAtPlayhead: Boolean) {
        val srcPath = _uiState.value.editorFilePath
        if (srcPath.isBlank()) {
            importFileForTool(UtilityToolId.AUDIO_EDITOR, uri)
            return
        }
        val srcFile = File(srcPath)
        val insertPos = playbackState.value.positionSec
        val currentCuts = _uiState.value.editorCuts
        val origName = _uiState.value.editorOriginalName
        pauseEditorPlayback()

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = if (insertAtPlayhead) "Inserting Clip (15ms Crossfade)" else "Appending Clip (15ms Crossfade)",
            initialStatus = "Copying clip...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val tempClipRes = storage.persistImportedUri(uri, editorTempDir(), "wav")
            val clipFile = tempClipRes.getOrNull()
            if (clipFile == null || !clipFile.exists()) {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(statusMessage = "Clip ဖတ်မရပါ။")
                }
                return@launchProtectedJob
            }

            val outFile = File(editorBackupsDir(), "ed_join_${System.currentTimeMillis()}.wav")
            try {
                val oldDur = ffmpeg.probeDurationSec(srcFile.absolutePath)
                val res = if (insertAtPlayhead) {
                    ffmpeg.insertClipAt(
                        sourceAudio = srcFile,
                        insertAtSec = insertPos,
                        insertedClip = clipFile,
                        outputFile = outFile,
                        tempWorkDir = editorTempDir()
                    ) { p -> updateProgress(p, "Inserting clip...") }
                } else {
                    ffmpeg.stitchTakesWithCrossfade(
                        inputFiles = listOf(srcFile, clipFile),
                        outputWavFile = outFile,
                        tempWorkDir = editorTempDir()
                    ) { p -> updateProgress(p, "Appending clip...") }
                }

                if (res.success && outFile.exists()) {
                    val newDur = ffmpeg.probeDurationSec(outFile.absolutePath)
                    val delta = if (newDur > 0.0 && oldDur > 0.0) max(0.0, newDur - oldDur) else ffmpeg.probeDurationSec(clipFile.absolutePath)
                    val updatedCuts = if (insertAtPlayhead && delta > 0.0) {
                        shiftEditorCuts(currentCuts, insertPos, insertPos, delta)
                    } else {
                        currentCuts
                    }

                    withContext(Dispatchers.Main) {
                        pushUndoSnapshot()
                        settingsStore.setUtilityQuickCutPath(outFile.absolutePath)
                        _uiState.value = _uiState.value.copy(
                            editorFilePath = outFile.absolutePath,
                            editorOriginalName = origName,
                            editorCuts = updatedCuts,
                            editorSelection = null,
                            editorSelectedCutId = null,
                            statusMessage = if (insertAtPlayhead) "Playhead နေရာတွင် Clip ထည့်ပြီးပါပြီ။" else "အဆုံးတွင် Clip ဆက်ပြီးပါပြီ။"
                        )
                        player.setCutRegions(updatedCuts.map { AudioTimeRange(it.startSec, it.endSec) })
                        val nextPlayhead = if (insertAtPlayhead) insertPos else oldDur
                        loadEditorFile(outFile, initialPlayheadSec = nextPlayhead, autoPlay = false)
                        saveEditorSession()
                    }
                } else {
                    outFile.delete()
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(statusMessage = "Clip ဆက်မရပါ။")
                    }
                }
            } finally {
                runCatching { if (clipFile.exists()) clipFile.delete() }
            }
        }
    }

    fun commitPunchInReplace(
        replaceStartSec: Double,
        replaceEndSec: Double,
        replacementFile: File,
        replacementDurationSec: Double,
        matchLevel: Boolean,
        lightDenoise: Boolean
    ) {
        val srcPath = _uiState.value.editorFilePath
        if (srcPath.isBlank()) {
            runCatching { replacementFile.delete() }
            return
        }
        val srcFile = File(srcPath)
        val currentCuts = _uiState.value.editorCuts
        val origName = _uiState.value.editorOriginalName
        pauseEditorPlayback()

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Punch-in Replace (18ms Crossfade)",
            initialStatus = "Splicing replacement clip...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val outFile = File(editorBackupsDir(), "ed_pi_${System.currentTimeMillis()}.wav")
            try {
                val oldDur = ffmpeg.probeDurationSec(srcFile.absolutePath)
                val res = ffmpeg.spliceReplaceSegment(
                    sourceAudio = srcFile,
                    replaceStartSec = replaceStartSec,
                    replaceEndSec = replaceEndSec,
                    replacementClip = replacementFile,
                    outputFile = outFile,
                    tempWorkDir = editorTempDir(),
                    crossfadeSec = 0.018,
                    matchLevel = matchLevel,
                    lightDenoise = lightDenoise
                ) { p -> updateProgress(p, "Splicing replacement...") }

                if (res.success && outFile.exists()) {
                    val newDur = ffmpeg.probeDurationSec(outFile.absolutePath)
                    val delta = if (newDur > 0.0 && oldDur > 0.0) {
                        newDur - oldDur
                    } else {
                        replacementDurationSec - max(0.0, replaceEndSec - replaceStartSec)
                    }
                    val shiftedCuts = shiftEditorCuts(currentCuts, replaceStartSec, replaceEndSec, delta)

                    withContext(Dispatchers.Main) {
                        pushUndoSnapshot()
                        settingsStore.setUtilityQuickCutPath(outFile.absolutePath)
                        _uiState.value = _uiState.value.copy(
                            editorFilePath = outFile.absolutePath,
                            editorOriginalName = origName,
                            editorCuts = shiftedCuts,
                            editorSelection = null,
                            editorSelectedCutId = null,
                            statusMessage = "Punch-in Replace ပြီးပါပြီ (Undo ပြန်လှန်နိုင်သည်)။"
                        )
                        player.setCutRegions(shiftedCuts.map { AudioTimeRange(it.startSec, it.endSec) })
                        loadEditorFile(outFile, initialPlayheadSec = replaceStartSec, autoPlay = false)
                        saveEditorSession()
                    }
                } else {
                    outFile.delete()
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(statusMessage = "Punch-in Replace မအောင်မြင်ပါ။")
                    }
                }
            } finally {
                runCatching { if (replacementFile.exists()) replacementFile.delete() }
            }
        }
    }

    private fun shiftEditorCuts(
        cuts: List<EditorCutItem>,
        replaceStart: Double,
        replaceEnd: Double,
        delta: Double
    ): List<EditorCutItem> {
        val out = mutableListOf<EditorCutItem>()
        for (cut in cuts) {
            when {
                cut.endSec <= replaceStart + 0.01 -> out.add(cut)
                cut.startSec >= replaceEnd - 0.01 -> {
                    val ns = max(0.0, cut.startSec + delta)
                    val ne = max(ns + 0.04, cut.endSec + delta)
                    out.add(cut.copy(startSec = ns, endSec = ne))
                }
                cut.startSec >= replaceStart && cut.endSec <= replaceEnd -> Unit // wholly replaced
                cut.startSec < replaceStart && cut.endSec <= replaceEnd -> {
                    if (replaceStart - cut.startSec >= 0.04) {
                        out.add(cut.copy(endSec = replaceStart))
                    }
                }
                cut.startSec >= replaceStart && cut.endSec > replaceEnd -> {
                    val repNewEnd = replaceEnd + delta
                    val ne = cut.endSec + delta
                    if (ne - repNewEnd >= 0.04) {
                        out.add(cut.copy(startSec = max(0.0, repNewEnd), endSec = max(0.04, ne)))
                    }
                }
                else -> {
                    // Cut spanned entire replacement: keep only part before replacement
                    if (replaceStart - cut.startSec >= 0.04) {
                        out.add(cut.copy(endSec = replaceStart))
                    }
                }
            }
        }
        return out.sortedBy { it.startSec }
    }

    // === FULL AUDIO EDITOR EXPORT ===
    fun exportEditorAudio(
        customTitle: String,
        targetFormat: String,
        normalizeLufs: Boolean
    ) {
        val srcPath = _uiState.value.editorFilePath
        if (srcPath.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Export လုပ်ရန် Audio ဖိုင် မရှိသေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val ext = targetFormat.lowercase(Locale.US).takeIf { it in listOf("wav", "mp3", "m4a") } ?: "wav"
        val cuts = _uiState.value.editorCuts.map { AudioTimeRange(it.startSec, it.endSec) }
        val baseName = customTitle.trim().ifEmpty {
            _uiState.value.editorOriginalName.substringBeforeLast('.').ifEmpty { "Edited_Audio" }
        }
        val outFile = File(storage.utilityTempDir(), "${storage.sanitizeProjectTitle(baseName)}_${System.currentTimeMillis()}.$ext")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Exporting Audio (${ext.uppercase(Locale.US)})",
            initialStatus = if (normalizeLufs) "Rendering & normalizing (-16 LUFS)..." else "Rendering edited audio...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val tempCutWav = File(editorTempDir(), "exp_cuts_${System.currentTimeMillis()}.wav")
            try {
                val workingInput: File
                if (cuts.isNotEmpty()) {
                    val cutRes = ffmpeg.renderAudioExcludingCuts(
                        sourceAudio = srcFile,
                        cutRegions = cuts,
                        outputFile = tempCutWav,
                        tempWorkDir = editorTempDir(),
                        exportAsMp3 = false
                    ) { p -> updateProgress(p * 0.6f, "Applying cuts...") }
                    if (!cutRes.success || !tempCutWav.exists()) {
                        withContext(Dispatchers.Main) {
                            _uiState.value = _uiState.value.copy(statusMessage = "Cuts render မအောင်မြင်ပါ။")
                        }
                        return@launchProtectedJob
                    }
                    workingInput = tempCutWav
                } else {
                    workingInput = srcFile
                }

                val finalRes = when {
                    normalizeLufs -> ffmpeg.normalizeLoudness(workingInput, outFile) { p ->
                        updateProgress(0.6f + p * 0.4f, "Normalizing (-16 LUFS)...")
                    }
                    workingInput == tempCutWav && ext == "wav" -> {
                        workingInput.copyTo(outFile, overwrite = true)
                        com.tkr.voicestudio.core.engine.audio.FfmpegRunResult(true, false, outFile.absolutePath, "", 0L)
                    }
                    else -> ffmpeg.convertFormat(workingInput, outFile, ext) { p ->
                        updateProgress(0.6f + p * 0.4f, "Encoding ${ext.uppercase(Locale.US)}...")
                    }
                }

                if (finalRes.success && outFile.exists()) {
                    val mime = when (ext) {
                        "mp3" -> "audio/mpeg"
                        "m4a" -> "audio/mp4"
                        else -> "audio/wav"
                    }
                    val dlRes = storage.exportToPublicDownloads(
                        sourceFile = outFile,
                        projectTitle = baseName,
                        suffix = "",
                        extension = ext,
                        mimeType = mime
                    )
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(
                            lastOutputFile = outFile,
                            lastOutputTool = UtilityToolId.AUDIO_EDITOR,
                            statusMessage = if (dlRes.success) {
                                "Export ပြီး: ${dlRes.displayPath}"
                            } else {
                                "Rendered (Downloads err: ${dlRes.errorMessage})"
                            }
                        )
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(statusMessage = "Export မအောင်မြင်ပါ။")
                    }
                }
            } finally {
                runCatching { if (tempCutWav.exists()) tempCutWav.delete() }
            }
        }
    }

    // === 3 QUICK TOOLS ===
    fun runFormatConvert(targetFormat: String) {
        val srcPath = _uiState.value.persistentFiles.convertPath
        if (srcPath.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Convert လုပ်မည့်ဖိုင်ကို အရင်ရွေးပေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val ext = targetFormat.lowercase(Locale.US)
        val outFile = File(storage.utilityTempDir(), "${srcFile.nameWithoutExtension}_converted_${System.currentTimeMillis()}.$ext")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Format Converter (${ext.uppercase(Locale.US)})",
            initialStatus = "Converting to ${ext.uppercase(Locale.US)}...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.convertFormat(srcFile, outFile, ext) { p ->
                updateProgress(p, "Converting...")
            }
            withContext(Dispatchers.Main) {
                if (res.success && outFile.exists()) {
                    _uiState.value = _uiState.value.copy(
                        lastOutputFile = outFile,
                        lastOutputTool = UtilityToolId.FORMAT_CONVERT,
                        statusMessage = "${ext.uppercase(Locale.US)} ပြောင်းပြီးပါပြီ (${outFile.name})"
                    )
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Convert မအောင်မြင်ပါ။")
                }
            }
        }
    }

    fun runLoudnessNormalize(exportAsMp3: Boolean = false) {
        val srcPath = _uiState.value.persistentFiles.normalizePath
        if (srcPath.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Normalize လုပ်မည့်ဖိုင်ကို အရင်ရွေးပေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val ext = if (exportAsMp3) "mp3" else "wav"
        val outFile = File(storage.utilityTempDir(), "${srcFile.nameWithoutExtension}_norm_${System.currentTimeMillis()}.$ext")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Loudness Normalizer (-16 LUFS)",
            initialStatus = "Normalizing & denoising...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.normalizeLoudness(srcFile, outFile) { p ->
                updateProgress(p, "Normalizing (-16 LUFS)...")
            }
            withContext(Dispatchers.Main) {
                if (res.success && outFile.exists()) {
                    _uiState.value = _uiState.value.copy(
                        lastOutputFile = outFile,
                        lastOutputTool = UtilityToolId.LOUDNESS_NORM,
                        statusMessage = "Normalize ပြီးပါပြီ (${outFile.name})"
                    )
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Normalize မအောင်မြင်ပါ။")
                }
            }
        }
    }

    fun runVideoToAudio() {
        val srcPath = _uiState.value.persistentFiles.videoExtractPath
        if (srcPath.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Video ဖိုင်ကို အရင်ရွေးပေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val outFile = File(storage.utilityTempDir(), "${srcFile.nameWithoutExtension}_extracted_${System.currentTimeMillis()}.wav")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Video-to-Audio Extractor",
            initialStatus = "Extracting 48kHz WAV...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.extractAudioFromVideo(srcFile, outFile) { p ->
                updateProgress(p, "Extracting audio track...")
            }
            withContext(Dispatchers.Main) {
                if (res.success && outFile.exists()) {
                    _uiState.value = _uiState.value.copy(
                        lastOutputFile = outFile,
                        lastOutputTool = UtilityToolId.VIDEO_TO_AUDIO,
                        statusMessage = "Audio ထုတ်ယူပြီးပါပြီ (${outFile.name})"
                    )
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Video မှ Audio ထုတ်မရပါ။")
                }
            }
        }
    }

    // === HANDOFF BRIDGES ===
    fun openLastOutputInAudioEditor(onOpened: () -> Unit) {
        val outFile = _uiState.value.lastOutputFile ?: return
        if (!outFile.exists()) return
        viewModelScope.launch {
            val dest = File(editorSessionDir(), "from_tool_${System.currentTimeMillis()}.${outFile.extension.ifEmpty { "wav" }}")
            withContext(Dispatchers.IO) { outFile.copyTo(dest, overwrite = true) }
            undoStack.clear()
            redoStack.clear()
            syncUndoFlags()
            settingsStore.setUtilityQuickCutPath(dest.absolutePath)
            _uiState.value = _uiState.value.copy(
                editorFilePath = dest.absolutePath,
                editorOriginalName = outFile.name,
                editorCuts = emptyList(),
                editorSelectedCutId = null,
                editorSelection = null
            )
            player.setCutRegions(emptyList())
            loadEditorFile(dest, initialPlayheadSec = 0.0, autoPlay = false)
            saveEditorSession()
            onOpened()
        }
    }

    fun exportLastOutputToDownloads(customTitle: String) {
        val outFile = _uiState.value.lastOutputFile ?: return
        viewModelScope.launch {
            val ext = outFile.extension.lowercase(Locale.US).ifEmpty { "wav" }
            val mime = when (ext) {
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                else -> "audio/wav"
            }
            val title = customTitle.trim().ifEmpty { outFile.nameWithoutExtension }
            val res = storage.exportToPublicDownloads(
                sourceFile = outFile,
                projectTitle = title,
                suffix = "",
                extension = ext,
                mimeType = mime
            )
            _uiState.value = _uiState.value.copy(
                statusMessage = if (res.success) "Export ပြီး: ${res.displayPath}" else "Export မအောင်မြင်ပါ: ${res.errorMessage}"
            )
        }
    }

    fun sendLastOutputToNewStage1Project(
        projectTitle: String,
        onProjectReady: (projectId: String) -> Unit
    ) {
        val outFile = _uiState.value.lastOutputFile ?: return
        viewModelScope.launch {
            sendAudioFileToNewProject(outFile, projectTitle, onProjectReady)
        }
    }

    fun sendCurrentEditorAudioToStage1(
        projectTitle: String,
        onProjectReady: (projectId: String) -> Unit
    ) {
        val srcPath = _uiState.value.editorFilePath
        if (srcPath.isBlank()) return
        val srcFile = File(srcPath)
        val cuts = _uiState.value.editorCuts.map { AudioTimeRange(it.startSec, it.endSec) }
        val safeTitle = projectTitle.trim().ifEmpty {
            _uiState.value.editorOriginalName.substringBeforeLast('.').ifEmpty { "Edited_Project" }
        }

        if (cuts.isEmpty()) {
            viewModelScope.launch {
                sendAudioFileToNewProject(srcFile, safeTitle, onProjectReady)
            }
            return
        }

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Preparing Audio for Stage 1",
            initialStatus = "Applying cuts...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val rendered = File(editorTempDir(), "stage1_send_${System.currentTimeMillis()}.wav")
            val res = ffmpeg.renderAudioExcludingCuts(srcFile, cuts, rendered, editorTempDir(), exportAsMp3 = false) { p ->
                updateProgress(p, "Rendering audio...")
            }
            if (res.success && rendered.exists()) {
                sendAudioFileToNewProject(rendered, safeTitle, onProjectReady)
                runCatching { rendered.delete() }
            } else {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(statusMessage = "Stage 1 သို့ ပို့မရပါ။")
                }
            }
        }
    }

    private suspend fun sendAudioFileToNewProject(
        sourceFile: File,
        safeTitle: String,
        onProjectReady: (projectId: String) -> Unit
    ) {
        val project = repo.createProject(
            title = safeTitle,
            hasScript = false,
            initialMode = WorkspaceMode.STAGE1_AUDIO
        )
        val dirs = storage.getProjectDirs(project.id)
        val destFile = File(
            dirs.masters,
            "${storage.sanitizeProjectTitle(project.title)}_RawMaster.${sourceFile.extension.ifEmpty { "wav" }}"
        )
        withContext(Dispatchers.IO) {
            sourceFile.copyTo(destFile, overwrite = true)
        }
        val probe = ffmpeg.probeAudioInfo(destFile.absolutePath)
        repo.registerLocalAudioAsset(
            projectId = project.id,
            role = AudioAssetRole.RAW_MASTER,
            file = destFile,
            originalFileName = destFile.name,
            durationSec = probe.durationSec,
            sampleRate = probe.sampleRate,
            bitDepth = 16
        )
        withContext(Dispatchers.Main) {
            onProjectReady(project.id)
        }
    }

    override fun onCleared() {
        saveEditorSession()
        player.release()
        super.onCleared()
    }
}
