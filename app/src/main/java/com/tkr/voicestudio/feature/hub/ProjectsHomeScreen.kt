package com.tkr.voicestudio.feature.hub

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.ProjectEntity
import com.tkr.voicestudio.data.local.db.ProjectStatus
import com.tkr.voicestudio.data.local.db.WorkspaceMode
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val EmphasizedDecelerate = CubicBezierEasing(0.2f, 0f, 0f, 1f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsHomeScreen(
    viewModel: HubViewModel,
    filterMenuExpanded: Boolean,
    onFilterMenuExpandedChange: (Boolean) -> Unit,
    onOpenWorkspace: (projectId: String) -> Unit
) {
    val studio = LocalStudioColors.current
    val state by viewModel.uiState.collectAsState()
    val previewPlayback by viewModel.previewPlaybackState.collectAsState()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    var headerVisible by remember { mutableStateOf(true) }
    var projectToComplete by remember { mutableStateOf<ProjectEntity?>(null) }
    var projectToDelete by remember { mutableStateOf<ProjectEntity?>(null) }
    var projectToRename by remember { mutableStateOf<ProjectEntity?>(null) }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -12f && headerVisible) {
                    headerVisible = false
                } else if (available.y > 12f && !headerVisible) {
                    headerVisible = true
                }
                return Offset.Zero
            }
        }
    }

    val headerTranslateY by animateDpAsState(
        targetValue = if (headerVisible) 0.dp else (-76).dp,
        animationSpec = tween(durationMillis = 220, easing = EmphasizedDecelerate),
        label = "headerTranslateY"
    )
    val headerAlpha by animateFloatAsState(
        targetValue = if (headerVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = EmphasizedDecelerate),
        label = "headerAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
            .nestedScroll(nestedScrollConnection)
    ) {
        if (state.projects.isEmpty()) {
            EmptyProjectsState(
                hasQueryOrFilter = state.searchQuery.isNotBlank() || state.filter != ProjectFilter.ALL,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = statusBarTop + 84.dp, bottom = 120.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = statusBarTop + 78.dp,
                    bottom = 124.dp,
                    start = 16.dp,
                    end = 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(state.projects, key = { it.id }) { project ->
                    ProjectCardItem(
                        project = project,
                        onClick = {
                            if (project.status == ProjectStatus.COMPLETED) {
                                viewModel.openCompletedManageSheet(project)
                            } else {
                                onOpenWorkspace(project.id)
                            }
                        },
                        onEditWorkspace = { onOpenWorkspace(project.id) },
                        onCompleteClick = { projectToComplete = project },
                        onReopenDraft = { viewModel.reopenAsDraft(project.id) },
                        onRenameClick = { projectToRename = project },
                        onDeleteClick = { projectToDelete = project }
                    )
                }
            }
        }

        // Top 48dp edge-to-edge gradient scrim matching canvas color
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(statusBarTop + 48.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(studio.bg, studio.bg.copy(alpha = 0.85f), Color.Transparent)
                    )
                )
        )

        // Collapsible Floating Single-Row Search + Inline Filter Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTop + 10.dp, start = 16.dp, end = 16.dp)
                .graphicsLayer {
                    translationY = headerTranslateY.toPx()
                    alpha = headerAlpha
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(24.dp),
                color = studio.pill,
                border = BorderStroke(1.dp, studio.out),
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search",
                        tint = studio.txt2,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.searchQuery.isEmpty()) {
                            Text(
                                text = "Search voice projects...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = studio.txt2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = viewModel::setSearchQuery,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = studio.txt),
                            cursorBrush = SolidColor(studio.acc),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.setSearchQuery("") },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear",
                                tint = studio.txt2,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Box {
                Surface(
                    onClick = { onFilterMenuExpandedChange(!filterMenuExpanded) },
                    modifier = Modifier.height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = if (state.filter == ProjectFilter.ALL) studio.pill else studio.accContainer,
                    border = BorderStroke(1.dp, studio.out),
                    shadowElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Filter",
                            tint = if (state.filter == ProjectFilter.ALL) studio.txt else studio.acc,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = state.filter.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (state.filter == ProjectFilter.ALL) studio.txt else studio.acc
                        )
                    }
                }

                DropdownMenu(
                    expanded = filterMenuExpanded,
                    onDismissRequest = { onFilterMenuExpandedChange(false) },
                    containerColor = studio.pill
                ) {
                    ProjectFilter.entries.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontWeight = if (state.filter == option) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (state.filter == option) studio.acc else studio.txt
                                )
                            },
                            onClick = {
                                viewModel.setFilter(option)
                                onFilterMenuExpandedChange(false)
                            }
                        )
                    }
                }
            }
        }
    }

    // === COMPLETE PROJECT STORAGE CLEANUP DIALOG ===
    projectToComplete?.let { target ->
        var keepRawTakes by remember(target.id) { mutableStateOf(target.keepRawTakesOnComplete) }
        val reclaimableBytes = remember(target.id, keepRawTakes) {
            viewModel.calculateReclaimableBytes(target.id, keepRawTakes)
        }
        val mbText = String.format(Locale.US, "%.2f MB", reclaimableBytes / (1024.0 * 1024.0))

        AlertDialog(
            onDismissRequest = { projectToComplete = null },
            containerColor = studio.pill,
            title = {
                Text("Complete Project?", color = studio.txt, style = MaterialTheme.typography.titleMedium)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Raw Master, Enhanced Master, Final .srt, .md Script နှင့် Take metadata များကို ဆက်သိမ်းထားပြီး temp/raw take ဖိုင်များကို ရှင်းလင်းပါမည်။",
                        style = MaterialTheme.typography.bodyMedium,
                        color = studio.txt2
                    )
                    Surface(
                        color = studio.surf,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, studio.out)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Keep Raw Takes", color = studio.txt, style = MaterialTheme.typography.labelLarge)
                                Text("Reclaimable: $mbText", color = studio.saveGreen, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = keepRawTakes, onCheckedChange = { keepRawTakes = it })
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.markProjectCompleted(target.id, keepRawTakes)
                        projectToComplete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = studio.saveGreen)
                ) {
                    Text("Mark Completed", color = if (studio.isDark) Color(0xFF0A261A) else Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { projectToComplete = null }) {
                    Text("Cancel", color = studio.txt2)
                }
            }
        )
    }

    // === RENAME PROJECT DIALOG ===
    projectToRename?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.title) }
        AlertDialog(
            onDismissRequest = { projectToRename = null },
            containerColor = studio.pill,
            title = { Text("Rename Project", color = studio.txt) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Project Title") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameProject(target.id, text)
                        projectToRename = null
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { projectToRename = null }) { Text("Cancel") }
            }
        )
    }

    // === DELETE PROJECT DIALOG ===
    projectToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { projectToDelete = null },
            containerColor = studio.pill,
            title = { Text("Delete Project?", color = studio.txt) },
            text = {
                Text(
                    text = "\"${target.title}\" နှင့် ၎င်း၏ အသံဖိုင်/စာတန်းထိုးအားလုံးကို အပြီးတိုင်ဖျက်မည်။",
                    color = studio.txt2
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteProject(target.id)
                        projectToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = studio.cutRed)
                ) { Text("Delete", color = if (studio.isDark) Color(0xFF2B0A0A) else Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { projectToDelete = null }) { Text("Cancel") }
            }
        )
    }

    // === COMPLETED PROJECT MANAGE & A/B LISTEN SHEET ===
    state.managingCompleted?.let { completed ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = viewModel::closeCompletedManageSheet,
            sheetState = sheetState,
            containerColor = studio.pill
        ) {
            CompletedProjectManageContent(
                assets = completed,
                playbackState = previewPlayback,
                onSwitchRole = viewModel::switchCompletedPreviewRole,
                onTogglePlay = viewModel::toggleCompletedPreviewPlay,
                onSeek = viewModel::seekCompletedPreview,
                onOpenEditor = {
                    val id = completed.project.id
                    viewModel.closeCompletedManageSheet()
                    onOpenWorkspace(id)
                },
                onReopenDraft = {
                    val id = completed.project.id
                    viewModel.reopenAsDraft(id) { onOpenWorkspace(id) }
                },
                onExportRaw = { viewModel.exportCompletedAsset(completed.project.id, AudioAssetRole.RAW_MASTER) },
                onExportEnhanced = { viewModel.exportCompletedAsset(completed.project.id, AudioAssetRole.ENHANCED_MASTER) },
                onExportSrt = { viewModel.exportCompletedSrt(completed.project.id) },
                onDelete = {
                    viewModel.closeCompletedManageSheet()
                    projectToDelete = completed.project
                }
            )
        }
    }
}

@Composable
private fun ProjectCardItem(
    project: ProjectEntity,
    onClick: () -> Unit,
    onEditWorkspace: () -> Unit,
    onCompleteClick: () -> Unit,
    onReopenDraft: () -> Unit,
    onRenameClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val studio = LocalStudioColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    val isCompleted = project.status == ProjectStatus.COMPLETED
    val badgeColor = if (isCompleted) studio.saveGreen else studio.markAmber
    val badgeLabel = if (isCompleted) "Completed" else "Draft"
    val modeLabel = when (project.activeMode) {
        WorkspaceMode.STAGE1_AUDIO -> "Stage 1 Audio"
        WorkspaceMode.STAGE2_SRT -> "Stage 2 SRT"
        else -> "Recorder"
    }
    val dateStr = remember(project.updatedAt) {
        SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(project.updatedAt))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 76.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = studio.surf,
        border = BorderStroke(1.dp, studio.out)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(studio.accContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (project.hasScript) Icons.Rounded.Description else Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = studio.acc,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = project.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = studio.txt,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = badgeColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "$modeLabel • $dateStr",
                        style = MaterialTheme.typography.bodySmall,
                        color = studio.txt2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Options",
                        tint = studio.txt2
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = studio.pill
                ) {
                    DropdownMenuItem(
                        text = { Text("Open Workspace", color = studio.txt) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = studio.acc) },
                        onClick = {
                            menuExpanded = false
                            onEditWorkspace()
                        }
                    )
                    if (!isCompleted) {
                        DropdownMenuItem(
                            text = { Text("Mark Completed", color = studio.saveGreen) },
                            leadingIcon = { Icon(Icons.Rounded.CheckCircle, null, tint = studio.saveGreen) },
                            onClick = {
                                menuExpanded = false
                                onCompleteClick()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text("Reopen as Draft", color = studio.markAmber) },
                            leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = studio.markAmber) },
                            onClick = {
                                menuExpanded = false
                                onReopenDraft()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename", color = studio.txt) },
                        onClick = {
                            menuExpanded = false
                            onRenameClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = studio.cutRed) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = studio.cutRed) },
                        onClick = {
                            menuExpanded = false
                            onDeleteClick()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CompletedProjectManageContent(
    assets: CompletedProjectAssets,
    playbackState: com.tkr.voicestudio.core.engine.waveform.PlaybackState,
    onSwitchRole: (String) -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Double) -> Unit,
    onOpenEditor: () -> Unit,
    onReopenDraft: () -> Unit,
    onExportRaw: () -> Unit,
    onExportEnhanced: () -> Unit,
    onExportSrt: () -> Unit,
    onDelete: () -> Unit
) {
    val studio = LocalStudioColors.current
    val hasRaw = assets.rawMasterFile != null
    val hasEnhanced = assets.enhancedMasterFile != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = assets.project.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = studio.txt,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Completed Master • A/B Listen & Re-Export",
                    style = MaterialTheme.typography.bodySmall,
                    color = studio.saveGreen
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.DeleteOutline, "Delete", tint = studio.cutRed)
            }
        }

        if (hasRaw || hasEnhanced) {
            Surface(
                color = studio.surf,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, studio.out)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = assets.previewRole == AudioAssetRole.RAW_MASTER,
                            onClick = { onSwitchRole(AudioAssetRole.RAW_MASTER) },
                            enabled = hasRaw,
                            label = { Text("Raw Master") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = studio.accContainer,
                                selectedLabelColor = studio.acc
                            )
                        )
                        FilterChip(
                            selected = assets.previewRole == AudioAssetRole.ENHANCED_MASTER,
                            onClick = { onSwitchRole(AudioAssetRole.ENHANCED_MASTER) },
                            enabled = hasEnhanced,
                            label = { Text("Enhanced Master") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = studio.saveGreen.copy(alpha = 0.2f),
                                selectedLabelColor = studio.saveGreen
                            )
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            onClick = onTogglePlay,
                            shape = CircleShape,
                            color = studio.acc,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = if (studio.isDark) Color(0xFF141B38) else Color.White
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            val maxDur = playbackState.durationSec.coerceAtLeast(0.1)
                            Slider(
                                value = (playbackState.positionSec / maxDur).toFloat().coerceIn(0f, 1f),
                                onValueChange = { frac -> onSeek(frac * maxDur) }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = SrtParserEngine.formatCompactTimestamp(playbackState.positionSec),
                                    style = StudioTextStyles.tabularTimestamp,
                                    color = studio.txt2
                                )
                                Text(
                                    text = SrtParserEngine.formatCompactTimestamp(playbackState.durationSec),
                                    style = StudioTextStyles.tabularTimestamp,
                                    color = studio.txt2
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = "Export to Download/TKR Voice Studio/",
            style = MaterialTheme.typography.labelLarge,
            color = studio.txt2
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onExportRaw,
                enabled = hasRaw,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Raw", maxLines = 1)
            }
            OutlinedButton(
                onClick = onExportEnhanced,
                enabled = hasEnhanced,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Master", maxLines = 1)
            }
            OutlinedButton(
                onClick = onExportSrt,
                enabled = assets.hasSrt,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(".SRT", maxLines = 1)
            }
        }

        HorizontalDivider(color = studio.out)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(onClick = onReopenDraft, modifier = Modifier.weight(1f)) {
                Text("Reopen Draft")
            }
            Button(onClick = onOpenEditor, modifier = Modifier.weight(1f)) {
                Text("Open Workspace")
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun EmptyProjectsState(
    hasQueryOrFilter: Boolean,
    modifier: Modifier = Modifier
) {
    val studio = LocalStudioColors.current
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(studio.accContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = studio.acc,
                modifier = Modifier.size(32.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = if (hasQueryOrFilter) "No matching projects" else "Ready to record",
            style = MaterialTheme.typography.titleMedium,
            color = studio.txt
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasQueryOrFilter) {
                "Search သို့မဟုတ် Filter ကို ပြန်ပြောင်းကြည့်ပါ။"
            } else {
                "ညာဘက်အောက်ခြေ + ခလုတ်ကိုနှိပ်ပြီး Voice-over Project အသစ်တစ်ခု စတင်ပါ။"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = studio.txt2
        )
    }
}

/**
 * New Voice Project Bottom Sheet opened by the detached + FAB.
 * Compact, status-bar-safe layout with fixed header/footer, bounded inner scroll,
 * inline Recording Mic (MIC vs UNPROCESSED) & Gain Boost (0–24 dB), and .json / .md script import.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewProjectBottomSheet(
    viewModel: HubViewModel,
    onDismiss: () -> Unit,
    onProjectCreated: (projectId: String) -> Unit
) {
    val studio = LocalStudioColors.current
    val app = LocalContext.current.applicationContext as TkrVoiceStudioApp
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val configuration = LocalConfiguration.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val bottomInset = maxOf(navBottom, imeBottom)
    val maxBodyHeight = (configuration.screenHeightDp.dp - statusTop - bottomInset - 180.dp)
        .coerceAtLeast(180.dp)

    var title by remember { mutableStateOf("") }
    var withScript by remember { mutableStateOf(true) }
    var rawMarkdown by remember { mutableStateOf("") }
    var scriptFileName by remember { mutableStateOf("script.md") }

    var activeBitDepth by remember { mutableStateOf(16) }
    var preferUnprocessed by remember { mutableStateOf(false) }
    var micGainDb by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        val snap = app.settingsStore.getSnapshot()
        activeBitDepth = snap.recordingBitDepth
        preferUnprocessed = snap.preferUnprocessedMic
        micGainDb = snap.recordingGainDb
    }

    val scriptPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.readMarkdownFromUri(uri) { name, content ->
                scriptFileName = name
                rawMarkdown = content
                if (title.isBlank()) {
                    title = name.substringBeforeLast('.')
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.statusBarsPadding(),
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = studio.pill,
        tonalElevation = 0.dp,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(studio.txt2.copy(alpha = 0.4f))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 20.dp)
        ) {
            // Fixed Header
            Text(
                text = "New Voice Project",
                style = MaterialTheme.typography.titleLarge,
                color = studio.txt,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(10.dp))

            // Bounded Scrollable Middle Body (fits naturally without scrolling on typical screens)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxBodyHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Project Title", maxLines = 1, softWrap = false) },
                    placeholder = {
                        Text(
                            text = "Export နာမည်အဖြစ် သုံးမည်",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterChip(
                        selected = withScript,
                        onClick = { withScript = true },
                        label = { Text("With Script", maxLines = 1, softWrap = false) },
                        leadingIcon = { Icon(Icons.Rounded.Description, null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = studio.accContainer,
                            selectedLabelColor = studio.acc
                        )
                    )
                    FilterChip(
                        selected = !withScript,
                        onClick = { withScript = false },
                        label = { Text("No Script", maxLines = 1, softWrap = false) },
                        leadingIcon = { Icon(Icons.Rounded.GraphicEq, null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = studio.accContainer,
                            selectedLabelColor = studio.acc
                        )
                    )
                }

                // Compact Inline Recording Mic & Gain Boost controls
                Surface(
                    color = studio.surf,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, studio.out)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Prefer UNPROCESSED Mic",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = studio.txt,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (preferUnprocessed) {
                                        "ON = Raw quiet mic"
                                    } else {
                                        "OFF = Standard MIC (loud)"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = studio.txt2,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = preferUnprocessed,
                                onCheckedChange = { checked ->
                                    preferUnprocessed = checked
                                    scope.launch {
                                        app.settingsStore.setRecordingDefaults(activeBitDepth, checked, micGainDb)
                                    }
                                }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Mic Input Gain Boost",
                                style = MaterialTheme.typography.bodySmall,
                                color = studio.txt2,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = String.format(Locale.US, "+%.0f dB", micGainDb),
                                style = StudioTextStyles.tabularTimestamp,
                                color = studio.acc,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Slider(
                            value = micGainDb,
                            onValueChange = { micGainDb = it },
                            onValueChangeFinished = {
                                scope.launch {
                                    app.settingsStore.setRecordingDefaults(activeBitDepth, preferUnprocessed, micGainDb)
                                }
                            },
                            valueRange = 0f..24f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                        )
                    }
                }

                if (withScript) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Script (.json / .md)",
                            style = MaterialTheme.typography.labelMedium,
                            color = studio.txt2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                scriptPicker.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp)
                        ) {
                            Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Import File",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    OutlinedTextField(
                        value = rawMarkdown,
                        onValueChange = { rawMarkdown = it },
                        label = { Text("Act JSON / Markdown Script", maxLines = 1, softWrap = false) },
                        placeholder = {
                            Text(
                                text = "{\"acts\": [...]} or # Act 1...",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Fixed Bottom CTA
            Button(
                onClick = {
                    val safeTitle = title.trim().ifEmpty {
                        "Voice_${SimpleDateFormat("MMdd_HHmm", Locale.US).format(Date())}"
                    }
                    scope.launch {
                        app.settingsStore.setRecordingDefaults(activeBitDepth, preferUnprocessed, micGainDb)
                        viewModel.createNewProject(
                            title = safeTitle,
                            withScript = withScript,
                            rawMarkdown = rawMarkdown,
                            scriptFileName = scriptFileName
                        ) { createdId ->
                            onDismiss()
                            onProjectCreated(createdId)
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
            ) {
                Icon(
                    Icons.Rounded.Mic,
                    null,
                    tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Start Recording",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    softWrap = false,
                    color = if (studio.isDark) Color(0xFF141B38) else Color.White
                )
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}
