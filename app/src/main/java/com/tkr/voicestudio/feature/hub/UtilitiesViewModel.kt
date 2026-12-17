package com.tkr.voicestudio.feature.hub

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.engine.waveform.CutSkippingAudioPlayer
import com.tkr.voicestudio.core.engine.waveform.PlaybackState
import com.tkr.voicestudio.core.engine.waveform.WaveformPeakData
import com.tkr.voicestudio.core.service.AudioJobCoordinator
import com.tkr.voicestudio.core.ui.waveform.WaveformSelectionRange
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
import java.io.File

enum class UtilityToolId(val title: String, val subtitle: String) {
    QUICK_CUT("Quick Cut / Trim", "Interactive waveform trim & save"),
    AUDIO_MERGE("Audio Merge / Join", "15ms smooth micro-crossfade stitch"),
    FORMAT_CONVERT("Format Converter", "WAV ↔ MP3 (192k) ↔ M4A"),
    LOUDNESS_NORM("Loudness Normalizer", "-16 LUFS broadcast clarity + denoise"),
    VIDEO_TO_AUDIO("Video-to-Audio", "Extract 48kHz WAV track from video")
}

data class UtilitiesUiState(
    val persistentFiles: UtilityPersistentFiles = UtilityPersistentFiles(),
    val quickCutPeaks: WaveformPeakData? = null,
    val quickCutSelection: WaveformSelectionRange? = null,
    val quickCutZoomDpPerSec: Float = 52f,
    val lastOutputFile: File? = null,
    val lastOutputTool: UtilityToolId? = null,
    val statusMessage: String? = null
)

/**
 * Manages the 5 P0 Standalone Creator Tools inside /utility_temp/.
 * Every imported file is copied immediately to internal storage & persisted in DataStore
 * so files survive tab switching, Back navigation, and app restarts.
 */
class UtilitiesViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TkrVoiceStudioApp
    private val storage = app.storageManager
    private val settingsStore = app.settingsStore
    private val ffmpeg = app.ffmpegEngine
    private val peakEngine = app.waveformPeakEngine
    private val repo = app.projectRepository

    private val player = CutSkippingAudioPlayer(application)
    val playbackState: StateFlow<PlaybackState> = player.state

    private val _uiState = MutableStateFlow(UtilitiesUiState())
    val uiState: StateFlow<UtilitiesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsStore.utilityFilesFlow.collectLatest { saved ->
                val verified = UtilityPersistentFiles(
                    quickCutPath = saved.quickCutPath.takeIf { it.isNotBlank() && File(it).exists() } ?: "",
                    mergePaths = saved.mergePaths.filter { it.isNotBlank() && File(it).exists() },
                    convertPath = saved.convertPath.takeIf { it.isNotBlank() && File(it).exists() } ?: "",
                    normalizePath = saved.normalizePath.takeIf { it.isNotBlank() && File(it).exists() } ?: "",
                    videoExtractPath = saved.videoExtractPath.takeIf { it.isNotBlank() && File(it).exists() } ?: ""
                )
                val prevQuickPath = _uiState.value.persistentFiles.quickCutPath
                _uiState.value = _uiState.value.copy(persistentFiles = verified)

                if (verified.quickCutPath.isNotEmpty() && verified.quickCutPath != prevQuickPath) {
                    loadQuickCutWaveformAndPlayer(File(verified.quickCutPath))
                }
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.value = _uiState.value.copy(statusMessage = null)
    }

    fun importFileForTool(tool: UtilityToolId, uri: Uri) {
        viewModelScope.launch {
            val fallbackExt = if (tool == UtilityToolId.VIDEO_TO_AUDIO) "mp4" else "wav"
            val result = storage.persistImportedUri(
                uri = uri,
                targetDir = storage.utilityTempDir(),
                fallbackExtension = fallbackExt
            )
            result.onSuccess { copied ->
                when (tool) {
                    UtilityToolId.QUICK_CUT -> {
                        settingsStore.setUtilityQuickCutPath(copied.absolutePath)
                        loadQuickCutWaveformAndPlayer(copied)
                    }
                    UtilityToolId.AUDIO_MERGE -> {
                        val updated = _uiState.value.persistentFiles.mergePaths + copied.absolutePath
                        settingsStore.setUtilityMergePaths(updated)
                    }
                    UtilityToolId.FORMAT_CONVERT -> {
                        settingsStore.setUtilityConvertPath(copied.absolutePath)
                    }
                    UtilityToolId.LOUDNESS_NORM -> {
                        settingsStore.setUtilityNormalizePath(copied.absolutePath)
                    }
                    UtilityToolId.VIDEO_TO_AUDIO -> {
                        settingsStore.setUtilityVideoExtractPath(copied.absolutePath)
                    }
                }
                _uiState.value = _uiState.value.copy(statusMessage = "Loaded: ${copied.name}")
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(statusMessage = "Import မအောင်မြင်ပါ: ${err.message}")
            }
        }
    }

    fun removeMergeFileAt(index: Int) {
        viewModelScope.launch {
            val list = _uiState.value.persistentFiles.mergePaths.toMutableList()
            if (index in list.indices) {
                list.removeAt(index)
                settingsStore.setUtilityMergePaths(list)
            }
        }
    }

    fun moveMergeFile(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            val list = _uiState.value.persistentFiles.mergePaths.toMutableList()
            if (fromIndex in list.indices && toIndex in list.indices) {
                val item = list.removeAt(fromIndex)
                list.add(toIndex, item)
                settingsStore.setUtilityMergePaths(list)
            }
        }
    }

    fun clearToolFile(tool: UtilityToolId) {
        viewModelScope.launch {
            when (tool) {
                UtilityToolId.QUICK_CUT -> {
                    player.pause()
                    settingsStore.setUtilityQuickCutPath("")
                    _uiState.value = _uiState.value.copy(quickCutPeaks = null, quickCutSelection = null)
                }
                UtilityToolId.AUDIO_MERGE -> settingsStore.setUtilityMergePaths(emptyList())
                UtilityToolId.FORMAT_CONVERT -> settingsStore.setUtilityConvertPath("")
                UtilityToolId.LOUDNESS_NORM -> settingsStore.setUtilityNormalizePath("")
                UtilityToolId.VIDEO_TO_AUDIO -> settingsStore.setUtilityVideoExtractPath("")
            }
        }
    }

    // === QUICK CUT WAVEFORM CONTROLS ===
    private fun loadQuickCutWaveformAndPlayer(file: File) {
        viewModelScope.launch {
            player.loadFile(file, initialPositionSec = 0.0, autoPlay = false)
            val cacheFile = File(storage.utilityTempDir(), "${file.nameWithoutExtension}.peaks")
            val peakRes = peakEngine.loadOrGeneratePeaks(file, cacheFile, storage.utilityTempDir())
            peakRes.onSuccess { peaks ->
                val defaultEnd = peaks.durationSec.coerceAtLeast(0.2)
                _uiState.value = _uiState.value.copy(
                    quickCutPeaks = peaks,
                    quickCutSelection = WaveformSelectionRange(0.0, defaultEnd)
                )
            }
        }
    }

    fun scrubQuickCut(sec: Double) = player.seekToSec(sec)
    fun toggleQuickCutPlay() = player.togglePlayPause()
    fun pauseQuickCutPlayer() = player.pause()

    fun setQuickCutZoom(dpPerSec: Float) {
        _uiState.value = _uiState.value.copy(quickCutZoomDpPerSec = dpPerSec.coerceIn(18f, 220f))
    }

    fun setQuickCutSelection(range: WaveformSelectionRange) {
        _uiState.value = _uiState.value.copy(quickCutSelection = range)
    }

    fun setQuickCutInAtPlayhead() {
        val pos = playbackState.value.positionSec
        val dur = _uiState.value.quickCutPeaks?.durationSec ?: playbackState.value.durationSec
        val currentEnd = _uiState.value.quickCutSelection?.endSec ?: dur
        val safeEnd = if (currentEnd <= pos + 0.1) dur.coerceAtLeast(pos + 0.2) else currentEnd
        _uiState.value = _uiState.value.copy(quickCutSelection = WaveformSelectionRange(pos, safeEnd))
    }

    fun setQuickCutOutAtPlayhead() {
        val pos = playbackState.value.positionSec
        val currentStart = _uiState.value.quickCutSelection?.startSec ?: 0.0
        val safeStart = if (currentStart >= pos - 0.1) (pos - 0.2).coerceAtLeast(0.0) else currentStart
        _uiState.value = _uiState.value.copy(quickCutSelection = WaveformSelectionRange(safeStart, pos))
    }

    // === RUN TOOLS (FOREGROUND SERVICE PROTECTED) ===
    fun runQuickCut(outputExtension: String = "wav") {
        val srcPath = _uiState.value.persistentFiles.quickCutPath
        val sel = _uiState.value.quickCutSelection
        if (srcPath.isBlank() || sel == null || sel.endSec <= sel.startSec + 0.05) {
            _uiState.value = _uiState.value.copy(statusMessage = "Trim လုပ်မည့် အပိုင်းကို အရင်ရွေးပေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val outFile = File(storage.utilityTempDir(), "${srcFile.nameWithoutExtension}_trim_${System.currentTimeMillis()}.$outputExtension")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Quick Cut / Trim",
            initialStatus = "Trimming audio...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.quickTrim(srcFile, outFile, sel.startSec, sel.endSec) { p ->
                updateProgress(p, "Trimming audio...")
            }
            withContext(Dispatchers.Main) {
                if (res.success && outFile.exists()) {
                    _uiState.value = _uiState.value.copy(
                        lastOutputFile = outFile,
                        lastOutputTool = UtilityToolId.QUICK_CUT,
                        statusMessage = "Trim ပြီးပါပြီ (${outFile.name})"
                    )
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Trim မအောင်မြင်ပါ။")
                }
            }
        }
    }

    fun runAudioMerge() {
        val files = _uiState.value.persistentFiles.mergePaths.map { File(it) }.filter { it.exists() }
        if (files.size < 2) {
            _uiState.value = _uiState.value.copy(statusMessage = "ပေါင်းရန် Audio ဖိုင် အနည်းဆုံး ၂ ဖိုင် ရွေးပေးပါ။")
            return
        }
        val outFile = File(storage.utilityTempDir(), "Merged_${System.currentTimeMillis()}.wav")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Audio Merge (15ms Crossfade)",
            initialStatus = "Stitching ${files.size} clips...",
            onCancelHook = { ffmpeg.cancelAll() }
        ) { updateProgress ->
            val res = ffmpeg.stitchTakesWithCrossfade(files, outFile, storage.utilityTempDir()) { p ->
                updateProgress(p, "Stitching clips...")
            }
            withContext(Dispatchers.Main) {
                if (res.success && outFile.exists()) {
                    _uiState.value = _uiState.value.copy(
                        lastOutputFile = outFile,
                        lastOutputTool = UtilityToolId.AUDIO_MERGE,
                        statusMessage = "Merge ပြီးပါပြီ (${outFile.name})"
                    )
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Merge မအောင်မြင်ပါ။")
                }
            }
        }
    }

    fun runFormatConvert(targetFormat: String) {
        val srcPath = _uiState.value.persistentFiles.convertPath
        if (srcPath.isBlank()) {
            _uiState.value = _uiState.value.copy(statusMessage = "Convert လုပ်မည့်ဖိုင်ကို အရင်ရွေးပေးပါ။")
            return
        }
        val srcFile = File(srcPath)
        val ext = targetFormat.lowercase()
        val outFile = File(storage.utilityTempDir(), "${srcFile.nameWithoutExtension}_converted_${System.currentTimeMillis()}.$ext")

        AudioJobCoordinator.launchProtectedJob(
            context = app,
            title = "Format Converter (${ext.uppercase()})",
            initialStatus = "Converting to ${ext.uppercase()}...",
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
                        statusMessage = "${ext.uppercase()} ပြောင်းပြီးပါပြီ (${outFile.name})"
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

    // === EXPORT RESULT TO Download/TKR Voice Studio/ ===
    fun exportLastOutputToDownloads(customTitle: String) {
        val outFile = _uiState.value.lastOutputFile ?: return
        viewModelScope.launch {
            val ext = outFile.extension.lowercase().ifEmpty { "wav" }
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

    // === HANDOFF BRIDGE: SEND UTILITY OUTPUT DIRECTLY TO STAGE 1 / NEW PROJECT ===
    fun sendLastOutputToNewStage1Project(
        projectTitle: String,
        onProjectReady: (projectId: String) -> Unit
    ) {
        val outFile = _uiState.value.lastOutputFile ?: return
        viewModelScope.launch {
            val safeTitle = projectTitle.trim().ifEmpty { outFile.nameWithoutExtension }
            val project = repo.createProject(
                title = safeTitle,
                hasScript = false,
                initialMode = WorkspaceMode.STAGE1_AUDIO
            )
            val dirs = storage.getProjectDirs(project.id)
            val destFile = File(
                dirs.masters,
                "${storage.sanitizeProjectTitle(project.title)}_RawMaster.${outFile.extension.ifEmpty { "wav" }}"
            )
            withContext(Dispatchers.IO) {
                outFile.copyTo(destFile, overwrite = true)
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
            onProjectReady(project.id)
        }
    }

    override fun onCleared() {
        player.release()
        super.onCleared()
    }
}
