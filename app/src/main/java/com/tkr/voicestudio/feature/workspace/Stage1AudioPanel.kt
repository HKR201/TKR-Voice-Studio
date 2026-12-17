package com.tkr.voicestudio.feature.workspace

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FirstPage
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LastPage
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.core.ui.waveform.InteractiveWaveformCanvas
import com.tkr.voicestudio.core.ui.waveform.WaveformOverlayKind
import com.tkr.voicestudio.core.ui.waveform.WaveformOverlayRegion
import com.tkr.voicestudio.core.ui.waveform.WaveformPalette
import com.tkr.voicestudio.core.ui.waveform.WaveformSelectionRange
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.TranscriptCueEntity
import com.tkr.voicestudio.data.local.db.WorkspaceMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Stage1AudioPanel(
    viewModel: WorkspaceViewModel,
    state: WorkspaceUiState,
    modifier: Modifier = Modifier
) {
    val studio = LocalStudioColors.current
    val playback by viewModel.playbackState.collectAsState()
    val listState = rememberLazyListState()

    var showSilenceSettingsSheet by remember { mutableStateOf(false) }

    val importRawLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importExternalAudio(uri, AudioAssetRole.RAW_MASTER)
        }
    }

    val attachEnhancedLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importExternalAudio(uri, AudioAssetRole.ENHANCED_MASTER)
        }
    }

    val activeCueIndex = remember(state.stage1Cues, playback.positionSec) {
        state.stage1Cues.indexOfFirst { cue ->
            playback.positionSec >= cue.startSec && playback.positionSec <= cue.endSec
        }
    }

    // 2-Way sync: keep active transcript line centered while playing or scrubbing
    LaunchedEffect(activeCueIndex) {
        if (activeCueIndex >= 0 && activeCueIndex < state.stage1Cues.size) {
            listState.animateScrollToItem(index = activeCueIndex, scrollOffset = -60)
        }
    }

    val overlays = remember(state.cutRegions, state.lockRegions) {
        buildList {
            state.cutRegions.forEach { cut ->
                add(WaveformOverlayRegion(cut.id, cut.startSec, cut.endSec, WaveformOverlayKind.CUT))
            }
            state.lockRegions.forEach { lock ->
                add(WaveformOverlayRegion(lock.id, lock.startSec, lock.endSec, WaveformOverlayKind.LOCK))
            }
        }
    }

    val waveformPalette = remember(studio) {
        WaveformPalette(
            surfaceColor = studio.surf,
            barActiveColor = studio.acc,
            barDimmedColor = studio.txt2.copy(alpha = 0.42f),
            playheadRed = studio.cutRed,
            cutFillColor = studio.cutRed.copy(alpha = 0.28f),
            cutBorderColor = studio.cutRed,
            lockFillColor = studio.saveGreen.copy(alpha = 0.26f),
            lockBorderColor = studio.saveGreen,
            selectionFillColor = studio.acc.copy(alpha = 0.22f),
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
                onClick = viewModel::runStage1GeminiRoughStt,
                enabled = state.activeAudioAsset != null,
                label = { Text("Run Gemini", style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(14.dp)) }
            )

            val silenceOn = state.project?.silenceEdgeEnabled == true
            FilterChip(
                selected = silenceOn,
                onClick = viewModel::toggleSilenceEdgeTrim,
                enabled = state.activeAudioAsset != null,
                label = {
                    Text(
                        text = if (silenceOn) "Silence-Edge: ON" else "Silence-Edge: OFF",
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = studio.saveGreen.copy(alpha = 0.2f),
                    selectedLabelColor = studio.saveGreen
                )
            )

            FilterChip(
                selected = false,
                onClick = { showSilenceSettingsSheet = true },
                label = { Text("Silence dB", style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(14.dp)) }
            )

            FilterChip(
                selected = false,
                onClick = viewModel::undoRegionEdit,
                enabled = state.canUndo,
                label = { Text("Undo", style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Icon(Icons.Rounded.Undo, null, modifier = Modifier.size(14.dp)) }
            )

            if (state.canRedo) {
                FilterChip(
                    selected = false,
                    onClick = viewModel::redoRegionEdit,
                    label = { Text("Redo", style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { Icon(Icons.Rounded.Redo, null, modifier = Modifier.size(14.dp)) }
                )
            }

            FilterChip(
                selected = false,
                onClick = { attachEnhancedLauncher.launch(arrayOf("audio/*")) },
                label = { Text("Attach Enhanced", style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(14.dp)) }
            )

            FilterChip(
                selected = false,
                onClick = { importRawLauncher.launch(arrayOf("audio/*")) },
                label = { Text("Import Raw", style = MaterialTheme.typography.labelSmall) }
            )

            FilterChip(
                selected = false,
                onClick = { viewModel.switchMode(WorkspaceMode.RECORDER) },
                label = { Text("Punch-in", style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Icon(Icons.Rounded.Mic, null, modifier = Modifier.size(14.dp)) }
            )
        }

        // === TOP HALF: CENTER-SYNCED ROUGH TRANSCRIPT SLOT ===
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
                when {
                    state.activeAudioAsset == null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Rounded.GraphicEq, null, tint = studio.acc, modifier = Modifier.size(36.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "Stage 1 Audio မရှိသေးပါ",
                                style = MaterialTheme.typography.titleMedium,
                                color = studio.txt
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Recorder မှ Takes များကို Stitch ပို့နိုင်သလို Audio ဖိုင်ကို တိုက်ရိုက် Import လုပ်နိုင်ပါသည်။",
                                style = MaterialTheme.typography.bodySmall,
                                color = studio.txt2
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(onClick = { viewModel.switchMode(WorkspaceMode.RECORDER) }) {
                                    Text("Go Recorder")
                                }
                                Button(onClick = { importRawLauncher.launch(arrayOf("audio/*")) }) {
                                    Text("Import Audio")
                                }
                            }
                        }
                    }

                    state.stage1Cues.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Audio Ready: ${state.activeAudioAsset.originalFileName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = studio.txt,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "အောက်ဘက် Interactive Waveform တွင် တိုက်ရိုက် Cut/Lock လုပ်နိုင်သလို Run Gemini နှိပ်ပြီး စာသားနှင့် တွဲဖက်ဖြတ်တောက်နိုင်ပါသည်။",
                                style = MaterialTheme.typography.bodySmall,
                                color = studio.txt2
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = viewModel::runStage1GeminiRoughStt,
                                colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Run Gemini Rough STT",
                                    color = if (studio.isDark) Color(0xFF141B38) else Color.White
                                )
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(state.stage1Cues, key = { _, cue -> cue.id }) { idx, cue ->
                                val isActive = idx == activeCueIndex
                                Stage1TranscriptRow(
                                    cue = cue,
                                    isActive = isActive,
                                    onTap = {
                                        viewModel.scrubPlayhead(cue.startSec)
                                        viewModel.setSelectionRange(WaveformSelectionRange(cue.startSec, cue.endSec))
                                    },
                                    onCutOrRestore = {
                                        if (cue.isDeleted) {
                                            viewModel.restoreDeletedStage1Cue(cue)
                                        } else {
                                            viewModel.cutTranscriptCueRange(cue)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // === BOTTOM HALF: THUMB-ZONE INTERACTIVE WAVEFORM DECK (24dp top corners) ===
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
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Row 1: Fixed 1-line Tabular Timestamp + Active Selection / Overlay Action Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val totalDur = state.waveformPeaks?.durationSec ?: playback.durationSec
                    Text(
                        text = "${SrtParserEngine.formatCompactTimestamp(playback.positionSec)} / ${SrtParserEngine.formatCompactTimestamp(totalDur)}",
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.txt
                    )

                    when {
                        state.selectedOverlayId != null -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    onClick = viewModel::deleteSelectedOverlay,
                                    shape = RoundedCornerShape(999.dp),
                                    color = studio.cutRed.copy(alpha = 0.16f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, null, tint = studio.cutRed, modifier = Modifier.size(14.dp))
                                        Text("Remove Region", style = MaterialTheme.typography.labelSmall, color = studio.cutRed)
                                    }
                                }
                                IconButton(
                                    onClick = { viewModel.selectOverlay(null) },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, null, tint = studio.txt2, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        state.selectionRange != null -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                SmallPrecisionChip("-0.5s") { viewModel.expandSelection(-0.5, 0.0) }
                                SmallIconPrecisionChip(Icons.Rounded.FirstPage) { viewModel.jumpToSelectionBoundary(false) }
                                SmallIconPrecisionChip(Icons.Rounded.LastPage) { viewModel.jumpToSelectionBoundary(true) }
                                SmallPrecisionChip("+0.5s") { viewModel.expandSelection(0.0, 0.5) }
                                IconButton(
                                    onClick = { viewModel.setSelectionRange(null) },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, null, tint = studio.txt2, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        else -> {
                            Text(
                                text = "Cuts: ${state.cutRegions.size} • Locks: ${state.lockRegions.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = studio.txt2
                            )
                        }
                    }
                }

                // Row 2: Interactive Zoomable Waveform (84dp)
                Box(modifier = Modifier.fillMaxWidth()) {
                    InteractiveWaveformCanvas(
                        peakData = state.waveformPeaks,
                        playheadSec = playback.positionSec,
                        dpPerSecond = state.zoomDpPerSec,
                        overlays = overlays,
                        selectedOverlayId = state.selectedOverlayId,
                        selectionRange = state.selectionRange,
                        palette = waveformPalette,
                        height = 84.dp,
                        onPlayheadScrub = viewModel::scrubPlayhead,
                        onZoomChange = viewModel::setZoom,
                        onSelectionChange = viewModel::setSelectionRange,
                        onOverlayTapped = { region -> viewModel.selectOverlay(region.id) }
                    )
                    if (state.isLoadingPeaks) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(RoundedCornerShape(14.dp))
                                .background(studio.surf.copy(alpha = 0.7f)),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        }
                    }
                }

                // Row 3: Thumb Action Row (Zoom · Play/Pause · In/Out · Cut · Lock)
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
                        onClick = viewModel::setSelectionInAtPlayhead,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text("In", style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = viewModel::setSelectionOutAtPlayhead,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text("Out", style = MaterialTheme.typography.labelMedium)
                    }

                    Button(
                        onClick = viewModel::addCutFromSelection,
                        enabled = state.selectionRange != null,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = studio.cutRed,
                            disabledContainerColor = studio.out
                        ),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ContentCut,
                            "Cut",
                            tint = if (state.selectionRange != null) {
                                if (studio.isDark) Color(0xFF2B0A0A) else Color.White
                            } else {
                                studio.txt2
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Button(
                        onClick = viewModel::addLockFromSelection,
                        enabled = state.selectionRange != null,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = studio.saveGreen,
                            disabledContainerColor = studio.out
                        ),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            "Lock Pause",
                            tint = if (state.selectionRange != null) {
                                if (studio.isDark) Color(0xFF0A261A) else Color.White
                            } else {
                                studio.txt2
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    // === IN-WORKSPACE SILENCE OVERRIDE BOTTOM SHEET ===
    if (showSilenceSettingsSheet) {
        val project = state.project
        var db by remember(project?.silenceThresholdDb) { mutableFloatStateOf(project?.silenceThresholdDb ?: -35f) }
        var minDur by remember(project?.silenceMinDurationSec) { mutableFloatStateOf(project?.silenceMinDurationSec ?: 0.28f) }
        var keepGap by remember(project?.silenceKeepGapSec) { mutableFloatStateOf(project?.silenceKeepGapSec ?: 0.15f) }

        ModalBottomSheet(
            onDismissRequest = { showSilenceSettingsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = studio.pill
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Project Silence-Edge Settings", style = MaterialTheme.typography.titleMedium, color = studio.txt)
                Text(
                    "Overrides global defaults for this project without interrupting playback.",
                    style = MaterialTheme.typography.bodySmall,
                    color = studio.txt2
                )

                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Threshold", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                        Text(String.format(Locale.US, "%.0f dB", db), style = StudioTextStyles.tabularTimestamp, color = studio.acc)
                    }
                    Slider(value = db, onValueChange = { db = it }, valueRange = -55f..-18f)
                }

                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Min Pause Duration", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                        Text(String.format(Locale.US, "%.2fs", minDur), style = StudioTextStyles.tabularTimestamp, color = studio.acc)
                    }
                    Slider(value = minDur, onValueChange = { minDur = it }, valueRange = 0.15f..1.20f)
                }

                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Keep-Gap Buffer", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                        Text(String.format(Locale.US, "%.2fs", keepGap), style = StudioTextStyles.tabularTimestamp, color = studio.acc)
                    }
                    Slider(value = keepGap, onValueChange = { keepGap = it }, valueRange = 0.04f..0.40f)
                }

                Button(
                    onClick = {
                        viewModel.updateProjectSilenceSettings(db, minDur, keepGap)
                        showSilenceSettingsSheet = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Apply to Project")
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun Stage1TranscriptRow(
    cue: TranscriptCueEntity,
    isActive: Boolean,
    onTap: () -> Unit,
    onCutOrRestore: () -> Unit
) {
    val studio = LocalStudioColors.current
    val bgColor = when {
        cue.isDeleted -> studio.cutRed.copy(alpha = 0.10f)
        isActive -> studio.accContainer.copy(alpha = 0.45f)
        else -> Color.Transparent
    }
    val borderColor = when {
        cue.isDeleted -> studio.cutRed.copy(alpha = 0.4f)
        isActive -> studio.acc
        else -> studio.out
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onTap),
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${SrtParserEngine.formatCompactTimestamp(cue.startSec)} → ${SrtParserEngine.formatCompactTimestamp(cue.endSec)}",
                    style = StudioTextStyles.tabularTimestamp,
                    color = if (cue.isDeleted) studio.cutRed else studio.acc
                )
                Text(
                    text = cue.text,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        textDecoration = if (cue.isDeleted) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = if (cue.isDeleted) studio.txt2 else studio.txt
                )
            }

            IconButton(
                onClick = onCutOrRestore,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = if (cue.isDeleted) Icons.Rounded.Undo else Icons.Rounded.ContentCut,
                    contentDescription = if (cue.isDeleted) "Restore" else "Cut phrase",
                    tint = if (cue.isDeleted) studio.saveGreen else studio.cutRed,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SmallPrecisionChip(label: String, onClick: () -> Unit) {
    val studio = LocalStudioColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = studio.surf,
        border = BorderStroke(1.dp, studio.out)
    ) {
        Text(
            text = label,
            style = StudioTextStyles.tabularTimestamp,
            color = studio.txt,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun SmallIconPrecisionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val studio = LocalStudioColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = studio.surf,
        border = BorderStroke(1.dp, studio.out)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = studio.acc,
            modifier = Modifier
                .padding(horizontal = 6.dp, vertical = 3.dp)
                .size(16.dp)
        )
    }
}
