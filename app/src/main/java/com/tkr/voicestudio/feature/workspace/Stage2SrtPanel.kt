package com.tkr.voicestudio.feature.workspace

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.core.ui.waveform.InteractiveWaveformCanvas
import com.tkr.voicestudio.core.ui.waveform.WaveformPalette
import com.tkr.voicestudio.core.ui.waveform.WaveformSelectionRange
import com.tkr.voicestudio.data.local.StudioSettings
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.TranscriptCueEntity
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Stage2SrtPanel(
    viewModel: WorkspaceViewModel,
    state: WorkspaceUiState,
    modifier: Modifier = Modifier
) {
    val studio = LocalStudioColors.current
    val playback by viewModel.playbackState.collectAsState()
    val listState = rememberLazyListState()

    var selectedCueId by remember { mutableStateOf<String?>(null) }
    var editingCueId by remember { mutableStateOf<String?>(null) }
    var showImportSrtDialog by remember { mutableStateOf(false) }
    var showSttProviderSheet by remember { mutableStateOf(false) }

    val srtPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSrtFromUri(uri)
    }

    val activeProvider = state.project?.sttProviderOverride ?: state.settings.defaultSttProvider
    val providerShortLabel = if (activeProvider == StudioSettings.STT_PROVIDER_GOOGLE_CLOUD) {
        "STT: Google Cloud"
    } else {
        "STT: Gemini"
    }

    val activeCueIndex = remember(state.stage2Cues, playback.positionSec) {
        state.stage2Cues.indexOfFirst { cue ->
            playback.positionSec >= cue.startSec && playback.positionSec <= cue.endSec
        }
    }

    LaunchedEffect(activeCueIndex, playback.isPlaying) {
        if (playback.isPlaying && editingCueId == null && activeCueIndex in state.stage2Cues.indices) {
            listState.animateScrollToItem(index = activeCueIndex, scrollOffset = -40)
        }
    }

    val highlightedCueId = editingCueId ?: selectedCueId
    val highlightedSelection = remember(highlightedCueId, state.stage2Cues) {
        state.stage2Cues.firstOrNull { it.id == highlightedCueId }?.let {
            WaveformSelectionRange(it.startSec, it.endSec)
        }
    }

    val waveformPalette = remember(studio) {
        WaveformPalette(
            surfaceColor = studio.surf,
            barActiveColor = studio.acc,
            barDimmedColor = studio.txt2.copy(alpha = 0.42f),
            playheadRed = studio.cutRed,
            cutFillColor = studio.cutRed.copy(alpha = 0.25f),
            cutBorderColor = studio.cutRed,
            lockFillColor = studio.saveGreen.copy(alpha = 0.25f),
            lockBorderColor = studio.saveGreen,
            selectionFillColor = studio.acc.copy(alpha = 0.24f),
            selectionHandleColor = studio.acc,
            rulerTextColor = studio.txt2,
            centerLineColor = studio.out
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        // === FIXED-HEIGHT SLIM CONTEXT STRIP (40dp) ===
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = false,
                onClick = viewModel::runStage2SrtGeneration,
                enabled = state.activeAudioAsset != null,
                label = { Text("Generate SRT", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(14.dp)) }
            )

            FilterChip(
                selected = true,
                onClick = { showSttProviderSheet = true },
                label = { Text(providerShortLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = studio.accContainer,
                    selectedLabelColor = studio.acc
                )
            )

            FilterChip(
                selected = false,
                onClick = { showImportSrtDialog = true },
                label = { Text("Import .SRT", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(14.dp)) }
            )

            FilterChip(
                selected = false,
                onClick = viewModel::addStage2CueAtPlayhead,
                label = { Text("Add Line", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(14.dp)) }
            )

            val isEnhancedActive = state.project?.activeAssetRole == AudioAssetRole.ENHANCED_MASTER
            FilterChip(
                selected = isEnhancedActive,
                onClick = viewModel::toggleRawEnhancedRole,
                label = {
                    Text(
                        text = if (isEnhancedActive) "Source: Enhanced" else "Source: Raw",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null, modifier = Modifier.size(14.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = studio.saveGreen.copy(alpha = 0.2f),
                    selectedLabelColor = studio.saveGreen
                )
            )
        }

        // === TOP HALF: STABLE SELECTABLE / EDITABLE SUBTITLE LIST ===
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Surface(
                color = studio.surf,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, studio.out),
                modifier = Modifier.fillMaxSize()
            ) {
                if (state.stage2Cues.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(Icons.Rounded.Subtitles, null, tint = studio.acc, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "Stage 2 SRT စာတန်းထိုး မရှိသေးပါ",
                            style = MaterialTheme.typography.titleMedium,
                            color = studio.txt
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Active Master Audio မှ Gemini / Google Cloud STT ဖြင့် ထုတ်နိုင်သလို ပြင်ပ .srt ဖိုင်ကို Paste/Import လုပ်နိုင်ပါသည်။",
                            style = MaterialTheme.typography.bodySmall,
                            color = studio.txt2
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showImportSrtDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = "Import .SRT",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = viewModel::runStage2SrtGeneration,
                                enabled = state.activeAudioAsset != null,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
                            ) {
                                Text(
                                    text = "Generate SRT",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (studio.isDark) Color(0xFF141B38) else Color.White
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(state.stage2Cues, key = { _, c -> c.id }) { idx, cue ->
                            val isPlayingActive = idx == activeCueIndex
                            val isSelected = selectedCueId == cue.id
                            val isEditing = editingCueId == cue.id

                            Stage2SubtitleCard(
                                index = idx,
                                cue = cue,
                                isPlayingActive = isPlayingActive,
                                isSelected = isSelected,
                                isEditing = isEditing,
                                isAudioPlaying = playback.isPlaying,
                                canMergeNext = idx < state.stage2Cues.lastIndex,
                                onSelectCard = {
                                    selectedCueId = cue.id
                                    if (editingCueId != null && editingCueId != cue.id) {
                                        editingCueId = null
                                    }
                                    viewModel.pauseMainPlayback()
                                    val midSec = (cue.startSec + cue.endSec) / 2.0
                                    viewModel.scrubPlayhead(midSec)
                                },
                                onEnterEditMode = {
                                    selectedCueId = cue.id
                                    editingCueId = cue.id
                                    viewModel.pauseMainPlayback()
                                    viewModel.scrubPlayhead(cue.startSec)
                                },
                                onExitEditMode = {
                                    editingCueId = null
                                },
                                onSaveText = { updatedText ->
                                    viewModel.updateStage2Cue(cue, updatedText, cue.startSec, cue.endSec)
                                },
                                onTogglePlay = viewModel::toggleMainPlayPause,
                                onSkipBack = { viewModel.scrubPlayhead(max(0.0, playback.positionSec - 2.0)) },
                                onSkipForward = { viewModel.scrubPlayhead(playback.positionSec + 2.0) },
                                onNudgeStart = { delta -> viewModel.nudgeStage2Cue(cue, deltaStart = delta, deltaEnd = 0.0) },
                                onNudgeEnd = { delta -> viewModel.nudgeStage2Cue(cue, deltaStart = 0.0, deltaEnd = delta) },
                                onSplit = { viewModel.splitStage2Cue(cue) },
                                onMergeNext = { viewModel.mergeStage2CueWithNext(cue) },
                                onDelete = {
                                    if (editingCueId == cue.id) editingCueId = null
                                    if (selectedCueId == cue.id) selectedCueId = null
                                    viewModel.deleteStage2Cue(cue.id)
                                }
                            )
                        }
                    }
                }
            }
        }

        // === BOTTOM HALF: THUMB-ZONE WAVEFORM SYNC DECK (24dp top corners) ===
        Surface(
            color = studio.pill,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            border = BorderStroke(1.dp, studio.out),
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val totalDur = state.waveformPeaks?.durationSec ?: playback.durationSec
                    Text(
                        text = "${SrtParserEngine.formatCompactTimestamp(playback.positionSec)} / ${SrtParserEngine.formatCompactTimestamp(totalDur)}",
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.txt
                    )
                    Text(
                        text = if (editingCueId != null) {
                            "Editing Timing • Drag handles"
                        } else {
                            "${state.stage2Cues.size} SRT lines"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = studio.acc,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                InteractiveWaveformCanvas(
                    peakData = state.waveformPeaks,
                    playheadSec = playback.positionSec,
                    dpPerSecond = state.zoomDpPerSec,
                    overlays = emptyList(),
                    selectionRange = highlightedSelection,
                    palette = waveformPalette,
                    height = 84.dp,
                    onInteractionStart = viewModel::pauseMainPlayback,
                    onPlayheadScrub = viewModel::scrubPlayhead,
                    onZoomChange = viewModel::setZoom,
                    onSelectionChange = if (editingCueId != null) { range ->
                        val target = state.stage2Cues.firstOrNull { it.id == editingCueId }
                        if (target != null) {
                            viewModel.updateStage2Cue(target, target.text, range.startSec, range.endSec)
                        }
                    } else {
                        null
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = viewModel::cycleZoomPreset,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Icon(Icons.Rounded.ZoomIn, "Zoom", modifier = Modifier.size(18.dp))
                    }

                    OutlinedButton(
                        onClick = { viewModel.scrubPlayhead(max(0.0, playback.positionSec - 0.5)) },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text(
                            text = "-0.5s",
                            style = StudioTextStyles.tabularTimestamp.copy(fontSize = 12.sp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Surface(
                        onClick = viewModel::toggleMainPlayPause,
                        enabled = state.activeAudioAsset != null,
                        shape = CircleShape,
                        color = studio.acc,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play/Pause",
                                tint = if (studio.isDark) Color(0xFF141B38) else Color.White
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.scrubPlayhead(playback.positionSec + 0.5) },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text(
                            text = "+0.5s",
                            style = StudioTextStyles.tabularTimestamp.copy(fontSize = 12.sp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    OutlinedButton(
                        onClick = viewModel::exportFinalSrt,
                        enabled = state.stage2Cues.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Text(".SRT", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }

    if (showImportSrtDialog) {
        var pastedSrt by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImportSrtDialog = false },
            containerColor = studio.pill,
            title = { Text("Import or Paste .SRT", color = studio.txt) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            showImportSrtDialog = false
                            // Use */* so Android/HyperOS file managers never grey out .srt files
                            srtPicker.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Pick .srt File", maxLines = 1, softWrap = false)
                    }
                    OutlinedTextField(
                        value = pastedSrt,
                        onValueChange = { pastedSrt = it },
                        label = { Text("Or Paste .srt / Timestamped Text") },
                        minLines = 5,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.importSrtFromText(pastedSrt)
                        showImportSrtDialog = false
                    }
                ) { Text("Load SRT") }
            },
            dismissButton = {
                TextButton(onClick = { showImportSrtDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSttProviderSheet) {
        var selectedProvider by remember(activeProvider) { mutableStateOf(activeProvider) }
        var selectedLang by remember(state.project?.sttLanguageCode) {
            mutableStateOf(state.project?.sttLanguageCode ?: state.settings.defaultSttLanguage)
        }

        ModalBottomSheet(
            onDismissRequest = { showSttProviderSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = studio.pill
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Stage 2 STT Provider & Language", style = MaterialTheme.typography.titleMedium, color = studio.txt)

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        selected = selectedProvider == StudioSettings.STT_PROVIDER_GEMINI,
                        onClick = { selectedProvider = StudioSettings.STT_PROVIDER_GEMINI },
                        label = { Text("Gemini Dynamic", maxLines = 1, softWrap = false) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = selectedProvider == StudioSettings.STT_PROVIDER_GOOGLE_CLOUD,
                        onClick = { selectedProvider = StudioSettings.STT_PROVIDER_GOOGLE_CLOUD },
                        label = { Text("Google Cloud", maxLines = 1, softWrap = false) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("my" to "Burmese (my)", "en" to "English (en)", "auto" to "Auto").forEach { (code, label) ->
                        FilterChip(
                            selected = selectedLang == code,
                            onClick = { selectedLang = code },
                            label = { Text(label, maxLines = 1, softWrap = false) }
                        )
                    }
                }

                Button(
                    onClick = {
                        viewModel.updateProjectSttSettings(selectedProvider, selectedLang)
                        showSttProviderSheet = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save for Project") }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun Stage2SubtitleCard(
    index: Int,
    cue: TranscriptCueEntity,
    isPlayingActive: Boolean,
    isSelected: Boolean,
    isEditing: Boolean,
    isAudioPlaying: Boolean,
    canMergeNext: Boolean,
    onSelectCard: () -> Unit,
    onEnterEditMode: () -> Unit,
    onExitEditMode: () -> Unit,
    onSaveText: (String) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onNudgeStart: (Double) -> Unit,
    onNudgeEnd: (Double) -> Unit,
    onSplit: () -> Unit,
    onMergeNext: () -> Unit,
    onDelete: () -> Unit
) {
    val studio = LocalStudioColors.current
    var draftText by remember(cue.id, cue.text) { mutableStateOf(cue.text) }

    val highlighted = isEditing || isSelected || isPlayingActive

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onSelectCard),
        color = when {
            isEditing -> studio.pill
            isSelected -> studio.accContainer.copy(alpha = 0.48f)
            isPlayingActive -> studio.accContainer.copy(alpha = 0.28f)
            else -> Color.Transparent
        },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (isEditing || isSelected) 1.5.dp else 1.dp,
            color = if (highlighted) studio.acc else studio.out
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "#${index + 1} • ${SrtParserEngine.formatExactTimestamp(cue.startSec)} → ${SrtParserEngine.formatExactTimestamp(cue.endSec)}",
                    style = StudioTextStyles.tabularTimestamp.copy(fontSize = 11.5.sp),
                    color = if (highlighted) studio.acc else studio.txt2,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (isEditing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (draftText != cue.text) {
                            Surface(
                                onClick = { onSaveText(draftText) },
                                shape = RoundedCornerShape(999.dp),
                                color = studio.saveGreen
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        null,
                                        tint = if (studio.isDark) Color(0xFF0A261A) else Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Save",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = if (studio.isDark) Color(0xFF0A261A) else Color.White
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = {
                                if (draftText != cue.text) onSaveText(draftText)
                                onExitEditMode()
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = studio.surf,
                            border = BorderStroke(1.dp, studio.out)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Minimize Edit",
                                tint = studio.txt2,
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(16.dp)
                            )
                        }
                    }
                } else {
                    Surface(
                        onClick = onEnterEditMode,
                        shape = RoundedCornerShape(999.dp),
                        color = if (isSelected) studio.acc else studio.surf,
                        border = BorderStroke(1.dp, if (isSelected) studio.acc else studio.out)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit Line",
                                tint = if (isSelected) {
                                    if (studio.isDark) Color(0xFF141B38) else Color.White
                                } else {
                                    studio.acc
                                },
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Edit",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) {
                                    if (studio.isDark) Color(0xFF141B38) else Color.White
                                } else {
                                    studio.acc
                                }
                            )
                        }
                    }
                }
            }

            if (!isEditing) {
                Text(
                    text = cue.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = studio.txt
                )
            }

            AnimatedVisibility(visible = isEditing) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        color = studio.surf,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, studio.out)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onSkipBack,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                            ) {
                                Icon(Icons.Rounded.FastRewind, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("-2s", style = StudioTextStyles.tabularTimestamp.copy(fontSize = 11.sp), maxLines = 1, softWrap = false)
                            }

                            Button(
                                onClick = onTogglePlay,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = studio.acc),
                                modifier = Modifier
                                    .weight(1.2f)
                                    .height(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (isAudioPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (isAudioPlaying) "Pause" else "Play",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    softWrap = false,
                                    color = if (studio.isDark) Color(0xFF141B38) else Color.White
                                )
                            }

                            OutlinedButton(
                                onClick = onSkipForward,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                            ) {
                                Text("+2s", style = StudioTextStyles.tabularTimestamp.copy(fontSize = 11.sp), maxLines = 1, softWrap = false)
                                Spacer(Modifier.width(3.dp))
                                Icon(Icons.Rounded.FastForward, null, modifier = Modifier.size(15.dp))
                            }
                        }
                    }

                    OutlinedTextField(
                        value = draftText,
                        onValueChange = { draftText = it },
                        label = { Text("Subtitle Text") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TimestampNudgeGroup(
                            label = "Start",
                            timeSec = cue.startSec,
                            onMinus = { onNudgeStart(-0.5) },
                            onPlus = { onNudgeStart(0.5) },
                            modifier = Modifier.weight(1f)
                        )
                        TimestampNudgeGroup(
                            label = "End",
                            timeSec = cue.endSec,
                            onMinus = { onNudgeEnd(-0.5) },
                            onPlus = { onNudgeEnd(0.5) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    HorizontalDivider(color = studio.out)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onSplit,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Split", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onMergeNext,
                            enabled = canMergeNext,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.MergeType, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Merge", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, "Delete Cue", tint = studio.cutRed)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimestampNudgeGroup(
    label: String,
    timeSec: Double,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val studio = LocalStudioColors.current
    Surface(
        modifier = modifier,
        color = studio.surf,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, studio.out)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "$label ${SrtParserEngine.formatExactTimestamp(timeSec)}",
                style = StudioTextStyles.tabularTimestamp.copy(fontSize = 11.sp),
                color = studio.txt2,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Surface(
                    onClick = onMinus,
                    shape = RoundedCornerShape(8.dp),
                    color = studio.pill,
                    border = BorderStroke(1.dp, studio.out),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "-0.5s",
                            style = StudioTextStyles.tabularTimestamp.copy(fontSize = 11.sp),
                            color = studio.txt,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                Surface(
                    onClick = onPlus,
                    shape = RoundedCornerShape(8.dp),
                    color = studio.pill,
                    border = BorderStroke(1.dp, studio.out),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "+0.5s",
                            style = StudioTextStyles.tabularTimestamp.copy(fontSize = 11.sp),
                            color = studio.txt,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}
