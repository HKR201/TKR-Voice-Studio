package com.tkr.voicestudio.feature.hub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FirstPage
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LastPage
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.ui.audio.PunchInReplaceSheet
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.core.ui.waveform.InteractiveWaveformCanvas
import com.tkr.voicestudio.core.ui.waveform.WaveformOverlayKind
import com.tkr.voicestudio.core.ui.waveform.WaveformOverlayRegion
import com.tkr.voicestudio.core.ui.waveform.WaveformPalette
import com.tkr.voicestudio.core.ui.waveform.WaveformSelectionRange
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

@Composable
fun UtilitiesScreen(
    viewModel: UtilitiesViewModel,
    activeTool: UtilityToolId?,
    onSelectTool: (UtilityToolId?) -> Unit,
    onOpenProjectInWorkspace: (projectId: String) -> Unit
) {
    val studio = LocalStudioColors.current
    val state by viewModel.uiState.collectAsState()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    if (activeTool == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(studio.bg)
                .verticalScroll(rememberScrollState())
                .padding(
                    top = statusBarTop + 18.dp,
                    bottom = 124.dp,
                    start = 16.dp,
                    end = 16.dp
                ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Creator Audio Utilities",
                style = MaterialTheme.typography.titleLarge,
                color = studio.txt
            )
            Text(
                text = "Standalone Audio Editor & quick FFmpeg tools persisted inside utility_temp.",
                style = MaterialTheme.typography.bodySmall,
                color = studio.txt2
            )

            UtilityToolId.entries.forEach { tool ->
                val loadedSummary = when (tool) {
                    UtilityToolId.AUDIO_EDITOR -> state.editorOriginalName.takeIf { state.editorFilePath.isNotBlank() && it.isNotBlank() }
                    UtilityToolId.FORMAT_CONVERT -> state.persistentFiles.convertPath.takeIf { it.isNotBlank() }?.let { File(it).name }
                    UtilityToolId.LOUDNESS_NORM -> state.persistentFiles.normalizePath.takeIf { it.isNotBlank() }?.let { File(it).name }
                    UtilityToolId.VIDEO_TO_AUDIO -> state.persistentFiles.videoExtractPath.takeIf { it.isNotBlank() }?.let { File(it).name }
                }

                UtilityToolCard(
                    tool = tool,
                    icon = iconForTool(tool),
                    loadedBadge = loadedSummary,
                    featured = tool == UtilityToolId.AUDIO_EDITOR,
                    onClick = { onSelectTool(tool) }
                )
            }
        }
    } else {
        UtilityDetailSubPage(
            tool = activeTool,
            viewModel = viewModel,
            state = state,
            onBack = {
                viewModel.pauseEditorPlayback()
                onSelectTool(null)
            },
            onOpenAudioEditor = { onSelectTool(UtilityToolId.AUDIO_EDITOR) },
            onOpenProjectInWorkspace = onOpenProjectInWorkspace
        )
    }
}

private fun iconForTool(tool: UtilityToolId): ImageVector = when (tool) {
    UtilityToolId.AUDIO_EDITOR -> Icons.Rounded.ContentCut
    UtilityToolId.FORMAT_CONVERT -> Icons.Rounded.SwapHoriz
    UtilityToolId.LOUDNESS_NORM -> Icons.Rounded.GraphicEq
    UtilityToolId.VIDEO_TO_AUDIO -> Icons.Rounded.Movie
}

@Composable
private fun UtilityToolCard(
    tool: UtilityToolId,
    icon: ImageVector,
    loadedBadge: String?,
    featured: Boolean,
    onClick: () -> Unit
) {
    val studio = LocalStudioColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = if (featured) 86.dp else 74.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = studio.surf,
        border = BorderStroke(if (featured) 1.5.dp else 1.dp, if (featured) studio.acc.copy(alpha = 0.5f) else studio.out)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (featured) studio.acc else studio.accContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (featured) (if (studio.isDark) Color(0xFF141B38) else Color.White) else studio.acc,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tool.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = studio.txt,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = tool.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = studio.txt2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (loadedBadge != null) {
                    Spacer(Modifier.height(2.dp))
                    Surface(
                        color = studio.saveGreen.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "Loaded: $loadedBadge",
                            style = MaterialTheme.typography.labelSmall,
                            color = studio.saveGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UtilityDetailSubPage(
    tool: UtilityToolId,
    viewModel: UtilitiesViewModel,
    state: UtilitiesUiState,
    onBack: () -> Unit,
    onOpenAudioEditor: () -> Unit,
    onOpenProjectInWorkspace: (projectId: String) -> Unit
) {
    val studio = LocalStudioColors.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val playback by viewModel.playbackState.collectAsState()

    var outputName by remember(tool, state.editorOriginalName) {
        mutableStateOf(
            if (tool == UtilityToolId.AUDIO_EDITOR && state.editorOriginalName.isNotBlank()) {
                state.editorOriginalName.substringBeforeLast('.')
            } else {
                ""
            }
        )
    }
    var editorExportFormat by remember { mutableStateOf("wav") }
    var editorNormalize by remember { mutableStateOf(false) } // Default OFF
    var convertTarget by remember { mutableStateOf("mp3") }
    var normMp3 by remember { mutableStateOf(false) }
    var punchInRange by remember { mutableStateOf<WaveformSelectionRange?>(null) }
    var pendingInsertAtPlayhead by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importFileForTool(tool, uri)
        }
    }

    val clipJoinPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.appendOrInsertClip(uri, insertAtPlayhead = pendingInsertAtPlayhead)
        }
    }

    DisposableEffect(tool) {
        onDispose { viewModel.pauseEditorPlayback() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
            .padding(top = statusBarTop + 14.dp, bottom = 114.dp, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = studio.txt)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(tool.title, style = MaterialTheme.typography.titleMedium, color = studio.txt)
                Text(tool.subtitle, style = MaterialTheme.typography.bodySmall, color = studio.txt2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tool) {
                UtilityToolId.AUDIO_EDITOR -> {
                    LoadedFileCard(
                        label = "Active Audio (Auto-Saved Session)",
                        fileName = state.editorOriginalName.takeIf { state.editorFilePath.isNotBlank() && it.isNotBlank() },
                        onPick = { filePicker.launch(arrayOf("audio/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )

                    if (state.editorFilePath.isNotBlank()) {
                        // Undo / Redo & Cut count bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = false,
                                onClick = viewModel::undoEditor,
                                enabled = state.canUndoEditor,
                                label = { Text("Undo", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                                leadingIcon = { Icon(Icons.Rounded.Undo, null, modifier = Modifier.size(14.dp)) }
                            )
                            FilterChip(
                                selected = false,
                                onClick = viewModel::redoEditor,
                                enabled = state.canRedoEditor,
                                label = { Text("Redo", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                                leadingIcon = { Icon(Icons.Rounded.Redo, null, modifier = Modifier.size(14.dp)) }
                            )
                            Surface(
                                color = studio.surf,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, studio.out)
                            ) {
                                Text(
                                    text = "Cuts: ${state.editorCuts.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = studio.txt2,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        // Waveform Deck Card
                        Surface(
                            color = studio.pill,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, studio.out)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val totalDur = state.editorPeaks?.durationSec ?: playback.durationSec
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${SrtParserEngine.formatCompactTimestamp(playback.positionSec)} / ${SrtParserEngine.formatCompactTimestamp(totalDur)}",
                                        style = StudioTextStyles.tabularTimestamp,
                                        color = studio.txt
                                    )
                                    state.editorSelection?.let { sel ->
                                        Text(
                                            text = "Sel: ${String.format(Locale.US, "%.2fs", max(0.0, sel.endSec - sel.startSec))}",
                                            style = StudioTextStyles.tabularTimestamp,
                                            color = studio.acc
                                        )
                                    }
                                }

                                // Contextual Region / Selection Precision Row
                                if (state.editorSelectedCutId != null || state.editorSelection != null) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (state.editorSelectedCutId != null) {
                                            Surface(
                                                onClick = viewModel::deleteSelectedEditorCut,
                                                shape = RoundedCornerShape(999.dp),
                                                color = studio.cutRed.copy(alpha = 0.16f)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Icon(Icons.Rounded.DeleteOutline, null, tint = studio.cutRed, modifier = Modifier.size(14.dp))
                                                    Text("Remove Selected Cut", style = MaterialTheme.typography.labelSmall, color = studio.cutRed, maxLines = 1, softWrap = false)
                                                }
                                            }
                                            EditorSmallChip("Cancel") { viewModel.selectEditorCut(null) }
                                        } else {
                                            EditorSmallChip("-0.5s") { viewModel.expandEditorSelection(-0.5, 0.0) }
                                            EditorSmallIconChip(Icons.Rounded.FirstPage) { viewModel.jumpToEditorSelectionBoundary(false) }
                                            EditorSmallIconChip(Icons.Rounded.LastPage) { viewModel.jumpToEditorSelectionBoundary(true) }
                                            EditorSmallChip("+0.5s") { viewModel.expandEditorSelection(0.0, 0.5) }
                                            EditorSmallChip("Clear") { viewModel.setEditorSelection(null) }
                                        }
                                    }
                                }

                                val overlays = remember(state.editorCuts) {
                                    state.editorCuts.map {
                                        WaveformOverlayRegion(it.id, it.startSec, it.endSec, WaveformOverlayKind.CUT)
                                    }
                                }
                                val palette = remember(studio) {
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

                                Box(modifier = Modifier.fillMaxWidth()) {
                                    InteractiveWaveformCanvas(
                                        peakData = state.editorPeaks,
                                        playheadSec = playback.positionSec,
                                        dpPerSecond = state.editorZoomDpPerSec,
                                        overlays = overlays,
                                        selectedOverlayId = state.editorSelectedCutId,
                                        selectionRange = state.editorSelection,
                                        palette = palette,
                                        height = 104.dp,
                                        onInteractionStart = viewModel::pauseEditorPlayback,
                                        onPlayheadScrub = viewModel::scrubEditor,
                                        onZoomChange = viewModel::setEditorZoom,
                                        onSelectionChange = viewModel::setEditorSelection,
                                        onOverlayTapped = { region -> viewModel.selectEditorCut(region.id) }
                                    )
                                    if (state.isLoadingEditorPeaks) {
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

                                // Primary Transport Row
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = viewModel::cycleEditorZoomPreset,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.height(42.dp)
                                    ) {
                                        Icon(Icons.Rounded.ZoomIn, "Zoom", modifier = Modifier.size(18.dp))
                                    }

                                    Surface(
                                        onClick = viewModel::toggleEditorPlay,
                                        shape = CircleShape,
                                        color = studio.acc,
                                        modifier = Modifier.size(46.dp)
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
                                        onClick = viewModel::setEditorInAtPlayhead,
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(42.dp)
                                    ) {
                                        Text("In", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                    }

                                    OutlinedButton(
                                        onClick = viewModel::setEditorOutAtPlayhead,
                                        contentPadding = PaddingValues(horizontal = 6.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(42.dp)
                                    ) {
                                        Text("Out", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                    }

                                    Button(
                                        onClick = viewModel::addEditorCutFromSelection,
                                        enabled = state.editorSelection != null,
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = studio.cutRed,
                                            disabledContainerColor = studio.out
                                        ),
                                        modifier = Modifier.height(42.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.ContentCut,
                                            "Cut",
                                            tint = if (state.editorSelection != null) {
                                                if (studio.isDark) Color(0xFF2B0A0A) else Color.White
                                            } else {
                                                studio.txt2
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Full Audio Editor Action Buttons (Punch-in Replace, Trim, Append, Insert)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    viewModel.pauseEditorPlayback()
                                    val dur = state.editorPeaks?.durationSec ?: playback.durationSec
                                    val pos = playback.positionSec
                                    punchInRange = state.editorSelection ?: WaveformSelectionRange(
                                        startSec = max(0.0, pos - 1.0),
                                        endSec = min(max(dur, pos + 0.2), pos + 1.0)
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = studio.acc),
                                modifier = Modifier.weight(1.25f)
                            ) {
                                Icon(
                                    Icons.Rounded.Mic,
                                    null,
                                    tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Punch-in Replace",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (studio.isDark) Color(0xFF141B38) else Color.White
                                )
                            }

                            OutlinedButton(
                                onClick = viewModel::trimEditorToSelection,
                                enabled = state.editorSelection != null,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Trim to Sel", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pendingInsertAtPlayhead = false
                                    clipJoinPicker.launch(arrayOf("audio/*"))
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.MergeType, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Append Clip", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }

                            OutlinedButton(
                                onClick = {
                                    pendingInsertAtPlayhead = true
                                    clipJoinPicker.launch(arrayOf("audio/*"))
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Insert at Play", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                            }
                        }

                        // Export Card (WAV / MP3 / M4A + Optional -16 LUFS Normalize + Send Stage 1)
                        Surface(
                            color = studio.surf,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, studio.out)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("Export Edited Audio", style = MaterialTheme.typography.titleSmall, color = studio.txt)
                                OutlinedTextField(
                                    value = outputName,
                                    onValueChange = { outputName = it },
                                    label = { Text("Output / Project Title") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("wav", "mp3", "m4a").forEach { fmt ->
                                        FilterChip(
                                            selected = editorExportFormat == fmt,
                                            onClick = { editorExportFormat = fmt },
                                            label = { Text(fmt.uppercase(Locale.US), maxLines = 1, softWrap = false) },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = studio.accContainer,
                                                selectedLabelColor = studio.acc
                                            )
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Normalize (-16 LUFS)", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                                        Text("Highpass + denoise + loudness match", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                                    }
                                    Switch(checked = editorNormalize, onCheckedChange = { editorNormalize = it })
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { viewModel.exportEditorAudio(outputName, editorExportFormat, editorNormalize) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = studio.saveGreen)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Download,
                                            null,
                                            tint = if (studio.isDark) Color(0xFF0A261A) else Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "Export ${editorExportFormat.uppercase(Locale.US)}",
                                            maxLines = 1,
                                            softWrap = false,
                                            color = if (studio.isDark) Color(0xFF0A261A) else Color.White
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.sendCurrentEditorAudioToStage1(outputName) { projectId ->
                                                onOpenProjectInWorkspace(projectId)
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Send Stage 1", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }

                UtilityToolId.FORMAT_CONVERT -> {
                    LoadedFileCard(
                        label = "Source Audio (Persistent)",
                        fileName = state.persistentFiles.convertPath.takeIf { it.isNotBlank() }?.let { File(it).name },
                        onPick = { filePicker.launch(arrayOf("audio/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("wav", "mp3", "m4a").forEach { fmt ->
                            FilterChip(
                                selected = convertTarget == fmt,
                                onClick = { convertTarget = fmt },
                                label = { Text(fmt.uppercase(Locale.US), maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    Button(
                        onClick = { viewModel.runFormatConvert(convertTarget) },
                        enabled = state.persistentFiles.convertPath.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Convert to ${convertTarget.uppercase(Locale.US)}", maxLines = 1, softWrap = false) }
                }

                UtilityToolId.LOUDNESS_NORM -> {
                    LoadedFileCard(
                        label = "Source Audio (Persistent)",
                        fileName = state.persistentFiles.normalizePath.takeIf { it.isNotBlank() }?.let { File(it).name },
                        onPick = { filePicker.launch(arrayOf("audio/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !normMp3, onClick = { normMp3 = false }, label = { Text("WAV 48kHz", maxLines = 1, softWrap = false) })
                        FilterChip(selected = normMp3, onClick = { normMp3 = true }, label = { Text("MP3 192k", maxLines = 1, softWrap = false) })
                    }
                    Button(
                        onClick = { viewModel.runLoudnessNormalize(normMp3) },
                        enabled = state.persistentFiles.normalizePath.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Normalize (-16 LUFS + Denoise)", maxLines = 1, softWrap = false) }
                }

                UtilityToolId.VIDEO_TO_AUDIO -> {
                    LoadedFileCard(
                        label = "Source Video (Persistent)",
                        fileName = state.persistentFiles.videoExtractPath.takeIf { it.isNotBlank() }?.let { File(it).name },
                        onPick = { filePicker.launch(arrayOf("video/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )
                    Button(
                        onClick = viewModel::runVideoToAudio,
                        enabled = state.persistentFiles.videoExtractPath.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Extract 48kHz Stereo WAV", maxLines = 1, softWrap = false) }
                }
            }

            // Output Export & Bridge Card for Quick Tools
            val outFile = state.lastOutputFile
            if (tool != UtilityToolId.AUDIO_EDITOR && outFile != null && outFile.exists() && state.lastOutputTool == tool) {
                Surface(
                    color = studio.surf,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, studio.saveGreen.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Output Ready: ${outFile.name}",
                            style = MaterialTheme.typography.titleSmall,
                            color = studio.saveGreen,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        OutlinedTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            label = { Text("Export / New Project Title") },
                            placeholder = { Text(outFile.nameWithoutExtension) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { viewModel.openLastOutputInAudioEditor(onOpenAudioEditor) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
                        ) {
                            Icon(
                                Icons.Rounded.Edit,
                                null,
                                tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Open in Audio Editor",
                                maxLines = 1,
                                softWrap = false,
                                color = if (studio.isDark) Color(0xFF141B38) else Color.White
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.exportLastOutputToDownloads(outputName) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Downloads", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.sendLastOutputToNewStage1Project(outputName) { projectId ->
                                        onOpenProjectInWorkspace(projectId)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Send Stage 1", maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }

    val activeRange = punchInRange
    if (activeRange != null && state.editorFilePath.isNotBlank()) {
        PunchInReplaceSheet(
            sourceAudioFile = File(state.editorFilePath),
            replaceStartSec = activeRange.startSec,
            replaceEndSec = activeRange.endSec,
            tempDir = viewModel.getEditorTempDir(),
            recorderEngine = viewModel.audioRecorderEngine,
            ffmpegEngine = viewModel.audioFfmpegEngine,
            settingsStore = viewModel.audioSettingsStore,
            onDismiss = { punchInRange = null },
            onCommitReplace = { repFile, repDur, matchLevel, lightDenoise ->
                viewModel.commitPunchInReplace(
                    replaceStartSec = activeRange.startSec,
                    replaceEndSec = activeRange.endSec,
                    replacementFile = repFile,
                    replacementDurationSec = repDur,
                    matchLevel = matchLevel,
                    lightDenoise = lightDenoise
                )
                punchInRange = null
            }
        )
    }
}

@Composable
private fun LoadedFileCard(
    label: String,
    fileName: String?,
    onPick: () -> Unit,
    onClear: () -> Unit
) {
    val studio = LocalStudioColors.current
    Surface(
        color = studio.surf,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, studio.out)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Rounded.AudioFile, null, tint = studio.acc)
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = studio.txt2)
                Text(
                    text = fileName ?: "No file selected",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (fileName != null) studio.txt else studio.txt2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (fileName != null) {
                IconButton(onClick = onClear, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, "Clear", tint = studio.txt2, modifier = Modifier.size(18.dp))
                }
            }
            OutlinedButton(
                onClick = onPick,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(if (fileName == null) "Select" else "Change", maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun EditorSmallChip(label: String, onClick: () -> Unit) {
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
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun EditorSmallIconChip(icon: ImageVector, onClick: () -> Unit) {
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
                .padding(horizontal = 7.dp, vertical = 4.dp)
                .size(16.dp)
        )
    }
}
