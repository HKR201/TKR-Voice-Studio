package com.tkr.voicestudio.feature.hub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.core.ui.waveform.InteractiveWaveformCanvas
import com.tkr.voicestudio.core.ui.waveform.WaveformPalette
import java.io.File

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
                    top = statusBarTop + 16.dp,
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
                text = "Loaded files persist in isolated utility_temp storage until cleared.",
                style = MaterialTheme.typography.bodySmall,
                color = studio.txt2
            )

            UtilityToolId.entries.forEach { tool ->
                val loadedSummary = when (tool) {
                    UtilityToolId.QUICK_CUT -> state.persistentFiles.quickCutPath.takeIf { it.isNotBlank() }?.let { File(it).name }
                    UtilityToolId.AUDIO_MERGE -> state.persistentFiles.mergePaths.takeIf { it.isNotEmpty() }?.let { "${it.size} files loaded" }
                    UtilityToolId.FORMAT_CONVERT -> state.persistentFiles.convertPath.takeIf { it.isNotBlank() }?.let { File(it).name }
                    UtilityToolId.LOUDNESS_NORM -> state.persistentFiles.normalizePath.takeIf { it.isNotBlank() }?.let { File(it).name }
                    UtilityToolId.VIDEO_TO_AUDIO -> state.persistentFiles.videoExtractPath.takeIf { it.isNotBlank() }?.let { File(it).name }
                }

                UtilityToolCard(
                    tool = tool,
                    icon = iconForTool(tool),
                    loadedBadge = loadedSummary,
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
                viewModel.pauseQuickCutPlayer()
                onSelectTool(null)
            },
            onOpenProjectInWorkspace = onOpenProjectInWorkspace
        )
    }
}

private fun iconForTool(tool: UtilityToolId): ImageVector = when (tool) {
    UtilityToolId.QUICK_CUT -> Icons.Rounded.ContentCut
    UtilityToolId.AUDIO_MERGE -> Icons.Rounded.MergeType
    UtilityToolId.FORMAT_CONVERT -> Icons.Rounded.SwapHoriz
    UtilityToolId.LOUDNESS_NORM -> Icons.Rounded.GraphicEq
    UtilityToolId.VIDEO_TO_AUDIO -> Icons.Rounded.Movie
}

@Composable
private fun UtilityToolCard(
    tool: UtilityToolId,
    icon: ImageVector,
    loadedBadge: String?,
    onClick: () -> Unit
) {
    val studio = LocalStudioColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 74.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = studio.surf,
        border = BorderStroke(1.dp, studio.out)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(studio.accContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = studio.acc, modifier = Modifier.size(22.dp))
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

@Composable
private fun UtilityDetailSubPage(
    tool: UtilityToolId,
    viewModel: UtilitiesViewModel,
    state: UtilitiesUiState,
    onBack: () -> Unit,
    onOpenProjectInWorkspace: (projectId: String) -> Unit
) {
    val studio = LocalStudioColors.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val playback by viewModel.playbackState.collectAsState()

    var outputName by remember(tool) { mutableStateOf("") }
    var convertTarget by remember { mutableStateOf("mp3") }
    var normMp3 by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importFileForTool(tool, uri)
        }
    }

    DisposableEffect(tool) {
        onDispose { viewModel.pauseQuickCutPlayer() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
            .padding(top = statusBarTop + 10.dp, bottom = 112.dp, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                Text(tool.subtitle, style = MaterialTheme.typography.bodySmall, color = studio.txt2)
            }
        }

        // Tool-specific interactive workspace
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tool) {
                UtilityToolId.QUICK_CUT -> {
                    val loadedPath = state.persistentFiles.quickCutPath
                    LoadedFileCard(
                        label = "Audio File (Persistent)",
                        fileName = loadedPath.takeIf { it.isNotBlank() }?.let { File(it).name },
                        onPick = { filePicker.launch(arrayOf("audio/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )

                    if (loadedPath.isNotBlank()) {
                        val palette = WaveformPalette(
                            surfaceColor = studio.surf,
                            barActiveColor = studio.acc,
                            barDimmedColor = studio.txt2.copy(alpha = 0.45f),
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

                        InteractiveWaveformCanvas(
                            peakData = state.quickCutPeaks,
                            playheadSec = playback.positionSec,
                            dpPerSecond = state.quickCutZoomDpPerSec,
                            overlays = emptyList(),
                            selectionRange = state.quickCutSelection,
                            palette = palette,
                            height = 104.dp,
                            onPlayheadScrub = viewModel::scrubQuickCut,
                            onZoomChange = viewModel::setQuickCutZoom,
                            onSelectionChange = viewModel::setQuickCutSelection
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pos: ${SrtParserEngine.formatCompactTimestamp(playback.positionSec)}",
                                style = StudioTextStyles.tabularTimestamp,
                                color = studio.txt
                            )
                            state.quickCutSelection?.let { sel ->
                                Text(
                                    text = "In ${SrtParserEngine.formatCompactTimestamp(sel.startSec)} → Out ${SrtParserEngine.formatCompactTimestamp(sel.endSec)}",
                                    style = StudioTextStyles.tabularTimestamp,
                                    color = studio.acc
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { viewModel.setQuickCutZoom(state.quickCutZoomDpPerSec * 0.75f) }) {
                                Icon(Icons.Rounded.ZoomOut, "Zoom Out", tint = studio.txt)
                            }
                            IconButton(onClick = { viewModel.setQuickCutZoom(state.quickCutZoomDpPerSec * 1.35f) }) {
                                Icon(Icons.Rounded.ZoomIn, "Zoom In", tint = studio.txt)
                            }
                            Surface(
                                onClick = viewModel::toggleQuickCutPlay,
                                shape = CircleShape,
                                color = studio.acc,
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "Play",
                                        tint = if (studio.isDark) Color(0xFF141B38) else Color.White
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = viewModel::setQuickCutInAtPlayhead,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) { Text("Set In") }
                            OutlinedButton(
                                onClick = viewModel::setQuickCutOutAtPlayhead,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) { Text("Set Out") }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { viewModel.runQuickCut("wav") },
                                modifier = Modifier.weight(1f)
                            ) { Text("Trim to WAV") }
                            OutlinedButton(
                                onClick = { viewModel.runQuickCut("mp3") },
                                modifier = Modifier.weight(1f)
                            ) { Text("Trim to MP3") }
                        }
                    }
                }

                UtilityToolId.AUDIO_MERGE -> {
                    val paths = state.persistentFiles.mergePaths
                    OutlinedButton(
                        onClick = { filePicker.launch(arrayOf("audio/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Add Audio Clip (${paths.size} loaded)")
                    }

                    if (paths.isNotEmpty()) {
                        Surface(
                            color = studio.surf,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, studio.out)
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                paths.forEachIndexed { idx, path ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${idx + 1}. ${File(path).name}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = studio.txt,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { viewModel.moveMergeFile(idx, idx - 1) },
                                            enabled = idx > 0,
                                            modifier = Modifier.size(32.dp)
                                        ) { Icon(Icons.Rounded.ArrowUpward, null, modifier = Modifier.size(16.dp)) }
                                        IconButton(
                                            onClick = { viewModel.moveMergeFile(idx, idx + 1) },
                                            enabled = idx < paths.lastIndex,
                                            modifier = Modifier.size(32.dp)
                                        ) { Icon(Icons.Rounded.ArrowDownward, null, modifier = Modifier.size(16.dp)) }
                                        IconButton(
                                            onClick = { viewModel.removeMergeFileAt(idx) },
                                            modifier = Modifier.size(32.dp)
                                        ) { Icon(Icons.Rounded.Close, null, tint = studio.cutRed, modifier = Modifier.size(16.dp)) }
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = viewModel::runAudioMerge,
                        enabled = paths.size >= 2,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Merge with 15ms Micro-Crossfade") }
                }

                UtilityToolId.FORMAT_CONVERT -> {
                    LoadedFileCard(
                        label = "Source Audio (Persistent)",
                        fileName = state.persistentFiles.convertPath.takeIf { it.isNotBlank() }?.let { File(it).name },
                        onPick = { filePicker.launch(arrayOf("audio/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("wav", "mp3", "m4a").forEach { fmt ->
                            FilterChip(
                                selected = convertTarget == fmt,
                                onClick = { convertTarget = fmt },
                                label = { Text(fmt.uppercase()) }
                            )
                        }
                    }
                    Button(
                        onClick = { viewModel.runFormatConvert(convertTarget) },
                        enabled = state.persistentFiles.convertPath.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Convert to ${convertTarget.uppercase()}") }
                }

                UtilityToolId.LOUDNESS_NORM -> {
                    LoadedFileCard(
                        label = "Source Audio (Persistent)",
                        fileName = state.persistentFiles.normalizePath.takeIf { it.isNotBlank() }?.let { File(it).name },
                        onPick = { filePicker.launch(arrayOf("audio/*")) },
                        onClear = { viewModel.clearToolFile(tool) }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !normMp3, onClick = { normMp3 = false }, label = { Text("WAV 48kHz") })
                        FilterChip(selected = normMp3, onClick = { normMp3 = true }, label = { Text("MP3 192k") })
                    }
                    Button(
                        onClick = { viewModel.runLoudnessNormalize(normMp3) },
                        enabled = state.persistentFiles.normalizePath.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Normalize (-16 LUFS + Highpass + Denoise)") }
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
                    ) { Text("Extract 48kHz Stereo WAV") }
                }
            }

            // Output Export & "Send to Stage 1 / New Project" Bridge
            val outFile = state.lastOutputFile
            if (outFile != null && outFile.exists() && state.lastOutputTool == tool) {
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
                            color = studio.saveGreen
                        )
                        OutlinedTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            label = { Text("Export / New Project Title") },
                            placeholder = { Text(outFile.nameWithoutExtension) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.exportLastOutputToDownloads(outputName) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Downloads", maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    viewModel.sendLastOutputToNewStage1Project(outputName) { projectId ->
                                        onOpenProjectInWorkspace(projectId)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Send Stage 1", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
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
            OutlinedButton(onClick = onPick) {
                Text(if (fileName == null) "Select" else "Change")
            }
        }
    }
}
