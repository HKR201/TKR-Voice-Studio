package com.tkr.voicestudio.feature.workspace

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tkr.voicestudio.core.engine.recorder.RecorderMeterState
import com.tkr.voicestudio.core.engine.script.DirectorCueType
import com.tkr.voicestudio.core.engine.script.DirectorScriptParser
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.data.local.db.ScriptBlockEntity
import com.tkr.voicestudio.data.local.db.ScriptScrollMode
import com.tkr.voicestudio.data.local.db.TakeItemEntity
import com.tkr.voicestudio.data.local.db.TakeStatus
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.max

@Composable
fun RecorderModeContent(
    viewModel: WorkspaceViewModel,
    state: WorkspaceUiState,
    hideContextStrip: Boolean = false,
    modifier: Modifier = Modifier
) {
    val studio = LocalStudioColors.current
    val context = LocalContext.current
    val meter by viewModel.meterState.collectAsState()
    val takePreviewPlayback by viewModel.takePreviewPlaybackState.collectAsState()

    var showPasteScriptDialog by remember { mutableStateOf(false) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startRecordingTake()
        }
    }

    val mdPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.readMarkdownUriAndSave(uri)
    }

    val triggerRecordOrStop = {
        if (meter.isRecording) {
            viewModel.stopRecordingTake()
        } else {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                viewModel.startRecordingTake()
            } else {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val hasPrevSpoken = remember(state.scriptBlocks, state.activeBlockIndex) {
        viewModel.hasPrevSpokenBlock(state.scriptBlocks, state.activeBlockIndex)
    }
    val hasNextSpoken = remember(state.scriptBlocks, state.activeBlockIndex) {
        viewModel.hasNextSpokenBlock(state.scriptBlocks, state.activeBlockIndex)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Auto-hides on long paragraphs to maximize Teleprompter reading height
        AnimatedVisibility(visible = !hideContextStrip) {
            RecorderContextStrip(
                state = state,
                meter = meter,
                onToggleScrollMode = viewModel::toggleScriptScrollMode,
                onSelectTopView = viewModel::setRecorderTopView,
                onCancelRetake = viewModel::cancelRetake,
                onOpenScriptImport = { showPasteScriptDialog = true }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            when (state.recorderTopView) {
                RecorderTopView.SCRIPT -> {
                    if (state.scriptBlocks.isEmpty()) {
                        LiveMeterDisplayCard(
                            meter = meter,
                            hint = "No .md script loaded — Live Audio Meter active",
                            onAddScript = { showPasteScriptDialog = true }
                        )
                    } else {
                        TeleprompterDisplayCard(
                            blocks = state.scriptBlocks,
                            takes = state.takes,
                            activeIndex = state.activeBlockIndex,
                            scrollMode = state.scriptDocument?.scrollMode ?: ScriptScrollMode.MANUAL,
                            autoScrollSpeed = state.scriptDocument?.autoScrollSpeed ?: 1.0f,
                            isRecording = meter.isRecording,
                            retakeState = state.retakeState,
                            isHeadingBlock = viewModel::isHeadingBlock,
                            onSelectBlock = { idx, block ->
                                viewModel.setActiveBlockIndex(idx)
                                if (state.retakeState != null && !viewModel.isHeadingBlock(block)) {
                                    viewModel.setRetakeEndAnchor(block.anchorKey)
                                }
                            },
                            onAutoAdvanceNext = viewModel::jumpToNextBlock,
                            onSpeedChange = viewModel::setAutoScrollSpeed
                        )
                    }
                }
                RecorderTopView.LIVE_METER -> {
                    LiveMeterDisplayCard(
                        meter = meter,
                        hint = "Studio 48kHz ${meter.actualBitDepth}-bit ${meter.actualSourceName} Capture",
                        onAddScript = if (state.scriptBlocks.isEmpty()) {
                            { showPasteScriptDialog = true }
                        } else {
                            null
                        }
                    )
                }
                RecorderTopView.TAKES -> {
                    TakeStackDisplayCard(
                        takes = state.takes,
                        activeAnchorKey = state.scriptBlocks.getOrNull(state.activeBlockIndex)?.anchorKey,
                        previewingTakeId = state.previewingTakeId,
                        isPreviewPlaying = takePreviewPlayback.isPlaying,
                        onTapTakeAnchor = { take -> viewModel.jumpToAnchorKey(take.startAnchorId) },
                        onTogglePreview = viewModel::togglePreviewTake,
                        onToggleStatus = viewModel::toggleTakeStatus,
                        onRetake = viewModel::startRetakeForTake,
                        onDelete = viewModel::deleteTake,
                        onStitchSavedToStage1 = { viewModel.stitchTakesToStage1(includeMarkedTakes = false) },
                        onStitchAllToStage1 = { viewModel.stitchTakesToStage1(includeMarkedTakes = true) }
                    )
                }
            }
        }

        RecorderControlDeck(
            meter = meter,
            hasPrevSpoken = hasPrevSpoken,
            hasNextSpoken = hasNextSpoken,
            pendingTakeDurationSec = state.pendingTake?.durationSec,
            isPendingPlaying = state.pendingTake != null &&
                takePreviewPlayback.isPlaying &&
                takePreviewPlayback.loadedFilePath == state.pendingTake.file.absolutePath,
            pendingPositionSec = if (state.pendingTake != null &&
                takePreviewPlayback.loadedFilePath == state.pendingTake.file.absolutePath
            ) {
                takePreviewPlayback.positionSec
            } else {
                0.0
            },
            retakeState = state.retakeState,
            onPrevBlock = viewModel::jumpToPrevBlock,
            onNextBlock = viewModel::jumpToNextBlock,
            onRecordOrStop = triggerRecordOrStop,
            onTogglePlayPending = viewModel::togglePlayPendingTake,
            onSkipPendingBack = { viewModel.skipPendingTakeBy(-2.0) },
            onSkipPendingForward = { viewModel.skipPendingTakeBy(2.0) },
            onDeletePending = { viewModel.decidePendingTake("DELETE") },
            onSavePendingGreen = { viewModel.decidePendingTake(TakeStatus.SAVED_GREEN) },
            onMarkPendingAmber = { viewModel.decidePendingTake(TakeStatus.MARKED_ORANGE) }
        )
    }

    if (showPasteScriptDialog) {
        var mdText by remember { mutableStateOf(state.scriptDocument?.rawMarkdown ?: "") }
        AlertDialog(
            onDismissRequest = { showPasteScriptDialog = false },
            containerColor = studio.pill,
            title = { Text("Director Script (.md)", color = studio.txt) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            showPasteScriptDialog = false
                            mdPicker.launch(arrayOf("text/*", "application/octet-stream"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import .md File")
                    }
                    OutlinedTextField(
                        value = mdText,
                        onValueChange = { mdText = it },
                        label = { Text("Paste Markdown ([Pause], [Breath], **Bold**)") },
                        minLines = 5,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.importOrReplaceMarkdownScript(mdText)
                        showPasteScriptDialog = false
                    }
                ) { Text("Load Script") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteScriptDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun RecorderContextStrip(
    state: WorkspaceUiState,
    meter: RecorderMeterState,
    onToggleScrollMode: () -> Unit,
    onSelectTopView: (RecorderTopView) -> Unit,
    onCancelRetake: () -> Unit,
    onOpenScriptImport: () -> Unit
) {
    val studio = LocalStudioColors.current
    val retake = state.retakeState

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (retake != null) {
            Surface(
                color = studio.markAmber.copy(alpha = 0.18f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, studio.markAmber.copy(alpha = 0.45f))
            ) {
                Text(
                    text = "Retake: ${retake.startAnchorKey} → ${retake.endAnchorKey} (Tap para for End)",
                    style = MaterialTheme.typography.labelSmall,
                    color = studio.markAmber,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            FilterChip(
                selected = false,
                onClick = onCancelRetake,
                label = { Text("Cancel Retake", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.Close, null, modifier = Modifier.size(14.dp)) }
            )
        } else {
            if (state.scriptBlocks.isNotEmpty()) {
                val isAuto = state.scriptDocument?.scrollMode == ScriptScrollMode.AUTO
                FilterChip(
                    selected = isAuto,
                    onClick = onToggleScrollMode,
                    label = { Text(if (isAuto) "Auto Scroll" else "Manual", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = studio.accContainer,
                        selectedLabelColor = studio.acc
                    )
                )
            }

            FilterChip(
                selected = state.recorderTopView == RecorderTopView.SCRIPT,
                onClick = { onSelectTopView(RecorderTopView.SCRIPT) },
                label = { Text(".md Script", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.Description, null, modifier = Modifier.size(14.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = studio.accContainer,
                    selectedLabelColor = studio.acc
                )
            )

            FilterChip(
                selected = state.recorderTopView == RecorderTopView.LIVE_METER,
                onClick = { onSelectTopView(RecorderTopView.LIVE_METER) },
                label = { Text("Live Meter", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.GraphicEq, null, modifier = Modifier.size(14.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = studio.accContainer,
                    selectedLabelColor = studio.acc
                )
            )

            FilterChip(
                selected = state.recorderTopView == RecorderTopView.TAKES,
                onClick = { onSelectTopView(RecorderTopView.TAKES) },
                label = { Text("Takes (${state.takes.size})", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) },
                leadingIcon = { Icon(Icons.Rounded.Layers, null, modifier = Modifier.size(14.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = studio.accContainer,
                    selectedLabelColor = studio.acc
                )
            )

            FilterChip(
                selected = false,
                onClick = onOpenScriptImport,
                label = { Text("Edit .md", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
            )

            Surface(
                color = studio.surf,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, studio.out)
            ) {
                Text(
                    text = "48kHz ${meter.actualBitDepth}b",
                    style = MaterialTheme.typography.labelSmall,
                    color = studio.txt2,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TeleprompterDisplayCard(
    blocks: List<ScriptBlockEntity>,
    takes: List<TakeItemEntity>,
    activeIndex: Int,
    scrollMode: String,
    autoScrollSpeed: Float,
    isRecording: Boolean,
    retakeState: RetakeState?,
    isHeadingBlock: (ScriptBlockEntity) -> Boolean,
    onSelectBlock: (Int, ScriptBlockEntity) -> Unit,
    onAutoAdvanceNext: () -> Unit,
    onSpeedChange: (Float) -> Unit
) {
    val studio = LocalStudioColors.current
    val listState = rememberLazyListState()

    LaunchedEffect(activeIndex) {
        if (activeIndex in blocks.indices) {
            listState.animateScrollToItem(index = activeIndex, scrollOffset = -16)
        }
    }

    // Auto-scroll advances directly between spoken paragraphs (automatically skips headings)
    LaunchedEffect(scrollMode, autoScrollSpeed, isRecording, activeIndex) {
        if (scrollMode == ScriptScrollMode.AUTO && isRecording && activeIndex in blocks.indices) {
            val currentBlock = blocks[activeIndex]
            if (isHeadingBlock(currentBlock)) {
                onAutoAdvanceNext()
                return@LaunchedEffect
            }
            val charCount = currentBlock.displayText.length.coerceAtLeast(25)
            val baseMs = (charCount * 95L)
            val intervalMs = (baseMs / autoScrollSpeed.coerceAtLeast(0.4f)).toLong().coerceIn(1800L, 18000L)
            delay(intervalMs)
            onAutoAdvanceNext()
        }
    }

    Surface(
        color = studio.surf,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, studio.out),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (scrollMode == ScriptScrollMode.AUTO) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Auto Speed", style = MaterialTheme.typography.labelSmall, color = studio.txt2)
                    Slider(
                        value = autoScrollSpeed,
                        onValueChange = onSpeedChange,
                        valueRange = 0.5f..2.5f,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = String.format(Locale.US, "%.1fx", autoScrollSpeed),
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.acc
                    )
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(blocks, key = { _, b -> b.id }) { idx, block ->
                    val heading = isHeadingBlock(block)
                    if (heading) {
                        // Compact non-intrusive Section Divider (skipped by Prev/Next & Auto-Scroll)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp, start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(studio.acc)
                            )
                            Text(
                                text = block.displayText,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = studio.acc
                            )
                        }
                    } else {
                        val isActive = idx == activeIndex
                        val linkedTakesCount = takes.count { it.startAnchorId == block.anchorKey }
                        val isRetakeRange = retakeState != null &&
                            (block.anchorKey == retakeState.startAnchorKey || block.anchorKey == retakeState.endAnchorKey)

                        val cues = remember(block.parsedCuesJson) {
                            DirectorScriptParser.deserializeCues(block.parsedCuesJson)
                        }

                        val annotated = remember(block.displayText, cues, studio) {
                            buildAnnotatedString {
                                append(block.displayText)
                                for (cue in cues) {
                                    val s = cue.startIndex.coerceIn(0, block.displayText.length)
                                    val e = cue.endIndex.coerceIn(s, block.displayText.length)
                                    if (e <= s) continue
                                    when (cue.type) {
                                        DirectorCueType.PAUSE -> addStyle(
                                            SpanStyle(
                                                color = studio.markAmber,
                                                fontWeight = FontWeight.SemiBold,
                                                background = studio.markAmber.copy(alpha = 0.14f)
                                            ),
                                            s,
                                            e
                                        )
                                        DirectorCueType.BREATH -> addStyle(
                                            SpanStyle(
                                                color = studio.breathBlue,
                                                fontWeight = FontWeight.SemiBold,
                                                background = studio.breathBlue.copy(alpha = 0.14f)
                                            ),
                                            s,
                                            e
                                        )
                                        DirectorCueType.EMPHASIS -> addStyle(
                                            SpanStyle(
                                                color = studio.acc,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            s,
                                            e
                                        )
                                        DirectorCueType.HEADING -> Unit
                                    }
                                }
                            }
                        }

                        val borderColor = when {
                            isRetakeRange -> studio.markAmber
                            isActive -> studio.acc
                            else -> Color.Transparent
                        }
                        val bgColor = when {
                            isRetakeRange -> studio.markAmber.copy(alpha = 0.10f)
                            isActive -> studio.accContainer.copy(alpha = 0.40f)
                            else -> Color.Transparent
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectBlock(idx, block) },
                            color = bgColor,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(if (isActive || isRetakeRange) 1.5.dp else 0.dp, borderColor)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = block.anchorKey.uppercase(Locale.US),
                                        style = StudioTextStyles.tabularTimestamp,
                                        color = if (isActive) studio.acc else studio.txt2.copy(alpha = 0.7f)
                                    )
                                    if (linkedTakesCount > 0) {
                                        Surface(
                                            color = studio.saveGreen.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                text = "$linkedTakesCount take${if (linkedTakesCount > 1) "s" else ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = studio.saveGreen,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = annotated,
                                    style = StudioTextStyles.teleprompter,
                                    color = if (isActive) studio.txt else studio.txt.copy(alpha = 0.72f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveMeterDisplayCard(
    meter: RecorderMeterState,
    hint: String,
    onAddScript: (() -> Unit)? = null
) {
    val studio = LocalStudioColors.current
    Surface(
        color = studio.surf,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, if (meter.isClipping) studio.cutRed else studio.out),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = studio.txt2, modifier = Modifier.weight(1f))
                if (meter.isClipping) {
                    Surface(color = studio.cutRed, shape = RoundedCornerShape(8.dp)) {
                        Text(
                            text = "CLIP!",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 16.dp)
            ) {
                val bars = meter.recentBars
                if (bars.isEmpty()) return@Canvas
                val slotW = size.width / bars.size
                val barW = (slotW * 0.62f).coerceIn(3.dp.toPx(), 10.dp.toPx())
                val centerY = size.height / 2f
                val corner = CornerRadius(barW / 2f, barW / 2f)

                bars.forEachIndexed { idx, norm ->
                    val x = idx * slotW + (slotW - barW) / 2f
                    val halfH = max(3.dp.toPx(), norm * size.height * 0.46f)
                    val barColor = when {
                        norm >= 0.92f -> studio.cutRed
                        norm >= 0.75f -> studio.markAmber
                        meter.isRecording -> studio.acc
                        else -> studio.txt2.copy(alpha = 0.35f)
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, centerY - halfH),
                        size = Size(barW, halfH * 2f),
                        cornerRadius = corner
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(Locale.US, "Level: %.1f dBFS", meter.dbfs),
                    style = StudioTextStyles.tabularTimestamp,
                    color = if (meter.isClipping) studio.cutRed else studio.txt
                )
                if (onAddScript != null) {
                    OutlinedButton(
                        onClick = onAddScript,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text("Add .md Script", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun TakeStackDisplayCard(
    takes: List<TakeItemEntity>,
    activeAnchorKey: String?,
    previewingTakeId: String?,
    isPreviewPlaying: Boolean,
    onTapTakeAnchor: (TakeItemEntity) -> Unit,
    onTogglePreview: (TakeItemEntity) -> Unit,
    onToggleStatus: (TakeItemEntity) -> Unit,
    onRetake: (TakeItemEntity) -> Unit,
    onDelete: (TakeItemEntity) -> Unit,
    onStitchSavedToStage1: () -> Unit,
    onStitchAllToStage1: () -> Unit
) {
    val studio = LocalStudioColors.current
    val savedCount = takes.count { it.status == TakeStatus.SAVED_GREEN }

    Surface(
        color = studio.surf,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, studio.out),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (takes.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No takes recorded yet. Tap Record below to start.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = studio.txt2
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(takes, key = { it.id }) { take ->
                        val isGreen = take.status == TakeStatus.SAVED_GREEN
                        val stripeColor = if (isGreen) studio.saveGreen else studio.markAmber
                        val isLinkedActive = activeAnchorKey != null && take.startAnchorId == activeAnchorKey
                        val isThisPlaying = previewingTakeId == take.id && isPreviewPlaying

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isLinkedActive) studio.accContainer.copy(alpha = 0.25f) else studio.pill,
                            border = BorderStroke(1.dp, if (isLinkedActive) studio.acc.copy(alpha = 0.5f) else studio.out)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(5.dp)
                                        .height(64.dp)
                                        .background(stripeColor)
                                )

                                IconButton(onClick = { onTogglePreview(take) }) {
                                    Icon(
                                        imageVector = if (isThisPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "Preview Take",
                                        tint = studio.acc
                                    )
                                }

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onTapTakeAnchor(take) }
                                        .padding(vertical = 8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Take #${take.orderIndex + 1}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = studio.txt
                                        )
                                        Text(
                                            text = SrtParserEngine.formatCompactTimestamp(take.durationSec),
                                            style = StudioTextStyles.tabularTimestamp,
                                            color = studio.txt2
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (isGreen) "Saved" else "Marked",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = stripeColor
                                        )
                                        if (!take.startAnchorId.isNullOrBlank()) {
                                            val anchorRange = if (!take.endAnchorId.isNullOrBlank() && take.endAnchorId != take.startAnchorId) {
                                                "${take.startAnchorId}→${take.endAnchorId}"
                                            } else {
                                                take.startAnchorId
                                            }
                                            Text(
                                                text = "• $anchorRange",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = studio.acc,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                IconButton(onClick = { onToggleStatus(take) }, modifier = Modifier.size(34.dp)) {
                                    Icon(
                                        imageVector = if (isGreen) Icons.Rounded.Check else Icons.Rounded.Bookmark,
                                        contentDescription = "Toggle Save/Mark",
                                        tint = stripeColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(onClick = { onRetake(take) }, modifier = Modifier.size(34.dp)) {
                                    Icon(
                                        imageVector = Icons.Rounded.Replay,
                                        contentDescription = "Retake",
                                        tint = studio.txt,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(onClick = { onDelete(take) }, modifier = Modifier.size(34.dp)) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete Take",
                                        tint = studio.cutRed,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onStitchSavedToStage1,
                        enabled = savedCount > 0,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = studio.saveGreen)
                    ) {
                        Text(
                            text = "Stitch Saved ($savedCount) → Stage 1",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (studio.isDark) Color(0xFF0A261A) else Color.White,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (takes.size > savedCount) {
                        OutlinedButton(
                            onClick = onStitchAllToStage1,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text("All (${takes.size})", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecorderControlDeck(
    meter: RecorderMeterState,
    hasPrevSpoken: Boolean,
    hasNextSpoken: Boolean,
    pendingTakeDurationSec: Double?,
    isPendingPlaying: Boolean,
    pendingPositionSec: Double,
    retakeState: RetakeState?,
    onPrevBlock: () -> Unit,
    onNextBlock: () -> Unit,
    onRecordOrStop: () -> Unit,
    onTogglePlayPending: () -> Unit,
    onSkipPendingBack: () -> Unit,
    onSkipPendingForward: () -> Unit,
    onDeletePending: () -> Unit,
    onSavePendingGreen: () -> Unit,
    onMarkPendingAmber: () -> Unit
) {
    val studio = LocalStudioColors.current
    val hasPending = pendingTakeDurationSec != null
    val recordScale by animateFloatAsState(
        targetValue = if (meter.isRecording) 0.94f else 1.0f,
        animationSpec = tween(durationMillis = 110),
        label = "recScale"
    )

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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Fixed 1-line Status / Tabular Timer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusLabel = when {
                    meter.isRecording -> if (retakeState != null) "● REC RETAKE" else "● RECORDING"
                    hasPending -> if (isPendingPlaying) "▶ Previewing Take..." else "Preview Take or Save / Mark"
                    retakeState != null -> "Retake Ready (${retakeState.startAnchorKey})"
                    else -> "Ready • ${meter.actualSourceName}"
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        meter.isRecording -> studio.cutRed
                        hasPending -> studio.acc
                        else -> studio.txt2
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                val timerText = when {
                    meter.isRecording -> SrtParserEngine.formatCompactTimestamp(meter.elapsedSec)
                    hasPending -> "${SrtParserEngine.formatCompactTimestamp(pendingPositionSec)} / ${SrtParserEngine.formatCompactTimestamp(pendingTakeDurationSec ?: 0.0)}"
                    else -> "00:00.0"
                }
                Text(
                    text = timerText,
                    style = StudioTextStyles.tabularTimerLarge,
                    color = if (meter.isRecording) studio.cutRed else studio.txt
                )
            }

            // Row 1:
            // - Normal/Recording: Prev · ● Record / ■ Stop · Next
            // - Pending Review:   -2s  · ▶ Play / ❚❚ Pause · +2s
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasPending) {
                    OutlinedButton(
                        onClick = onSkipPendingBack,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Icon(Icons.Rounded.FastRewind, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("-2s", style = StudioTextStyles.tabularTimestamp, maxLines = 1, softWrap = false)
                    }

                    Surface(
                        onClick = onTogglePlayPending,
                        shape = CircleShape,
                        color = studio.acc,
                        shadowElevation = 4.dp,
                        modifier = Modifier.size(64.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isPendingPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPendingPlaying) "Pause Preview" else "Play Preview",
                                tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onSkipPendingForward,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Text("+2s", style = StudioTextStyles.tabularTimestamp, maxLines = 1, softWrap = false)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.FastForward, null, modifier = Modifier.size(18.dp))
                    }
                } else {
                    OutlinedButton(
                        onClick = onPrevBlock,
                        enabled = hasPrevSpoken,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Icon(Icons.Rounded.ChevronLeft, null, modifier = Modifier.size(18.dp))
                        Text("Prev", maxLines = 1, softWrap = false)
                    }

                    Surface(
                        onClick = onRecordOrStop,
                        shape = CircleShape,
                        color = studio.cutRed,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .size(64.dp)
                            .graphicsLayer {
                                scaleX = recordScale
                                scaleY = recordScale
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (meter.isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = if (meter.isRecording) "Stop Recording" else "Record",
                                tint = if (studio.isDark) Color(0xFF2B0A0A) else Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onNextBlock,
                        enabled = hasNextSpoken,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Text("Next", maxLines = 1, softWrap = false)
                        Icon(Icons.Rounded.ChevronRight, null, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Row 2: Zero-Lag Decision Deck (Delete · Save [Green] · Mark [Amber])
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onDeletePending,
                    enabled = hasPending,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        null,
                        tint = if (hasPending) studio.cutRed else studio.txt2,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Delete",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = if (hasPending) studio.cutRed else studio.txt2
                    )
                }

                Button(
                    onClick = onSavePendingGreen,
                    enabled = hasPending,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = studio.saveGreen,
                        disabledContainerColor = studio.out
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Icon(
                        Icons.Rounded.Check,
                        null,
                        tint = if (hasPending) (if (studio.isDark) Color(0xFF0A261A) else Color.White) else studio.txt2,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (retakeState != null) "Replace" else "Save",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = if (hasPending) (if (studio.isDark) Color(0xFF0A261A) else Color.White) else studio.txt2
                    )
                }

                Button(
                    onClick = onMarkPendingAmber,
                    enabled = hasPending,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = studio.markAmber,
                        disabledContainerColor = studio.out
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Icon(
                        Icons.Rounded.Bookmark,
                        null,
                        tint = if (hasPending) (if (studio.isDark) Color(0xFF2B1800) else Color.White) else studio.txt2,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Mark",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = if (hasPending) (if (studio.isDark) Color(0xFF2B1800) else Color.White) else studio.txt2
                    )
                }
            }
        }
    }
}
