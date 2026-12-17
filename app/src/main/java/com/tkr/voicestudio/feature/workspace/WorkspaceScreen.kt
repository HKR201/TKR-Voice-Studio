package com.tkr.voicestudio.feature.workspace

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.UploadFile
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.data.local.db.AudioAssetRole
import com.tkr.voicestudio.data.local.db.WorkspaceMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    projectId: String,
    onBack: () -> Unit
) {
    val studio = LocalStudioColors.current
    val application = LocalContext.current.applicationContext as Application
    val viewModel: WorkspaceViewModel = viewModel(
        key = "workspace_$projectId",
        factory = WorkspaceViewModel.Factory(application, projectId)
    )

    val state by viewModel.uiState.collectAsState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var showExportSheet by remember { mutableStateOf(false) }
    var forceShowMenus by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val attachEnhancedLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importExternalAudio(uri, AudioAssetRole.ENHANCED_MASTER)
        }
    }

    LaunchedEffect(state.statusMessage) {
        state.statusMessage?.let { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
            viewModel.clearStatusMessage()
        }
    }

    // Reset manual menu override whenever paragraph changes so auto-hide/auto-show works smoothly
    LaunchedEffect(state.activeBlockIndex) {
        forceShowMenus = false
    }

    DisposableEffect(projectId) {
        onDispose {
            viewModel.persistCurrentPositions()
            viewModel.pauseAllPlayback()
        }
    }

    BackHandler(enabled = true) {
        when {
            showExportSheet -> showExportSheet = false
            state.retakeState != null -> viewModel.cancelRetake()
            else -> {
                viewModel.persistCurrentPositions()
                viewModel.pauseAllPlayback()
                onBack()
            }
        }
    }

    val activeMode = state.project?.activeMode ?: WorkspaceMode.RECORDER
    val isEnhancedActive = state.project?.activeAssetRole == AudioAssetRole.ENHANCED_MASTER &&
        state.enhancedMasterAsset != null

    // Auto-hide top Mode Row & Context Strip when reading a long paragraph in Recorder Teleprompter
    val activeScriptBlock = state.scriptBlocks.getOrNull(state.activeBlockIndex)
    val isLongParagraph = activeMode == WorkspaceMode.RECORDER &&
        state.recorderTopView == RecorderTopView.SCRIPT &&
        state.retakeState == null &&
        activeScriptBlock != null &&
        !viewModel.isHeadingBlock(activeScriptBlock) &&
        (activeScriptBlock.displayText.length >= 165 || activeScriptBlock.displayText.count { it == '\n' } >= 3)

    val autoHideChrome = isLongParagraph && !forceShowMenus

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
            .padding(top = statusTop + 4.dp, bottom = navBottom)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // === 1. PERSISTENT WORKSPACE HEADER ===
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = {
                        viewModel.persistCurrentPositions()
                        viewModel.pauseAllPlayback()
                        onBack()
                    }
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Projects", tint = studio.txt)
                }

                Text(
                    text = state.project?.title ?: "Loading...",
                    style = MaterialTheme.typography.titleMedium,
                    color = studio.txt,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                // Subtle toggle button only when on a long paragraph so user can reveal/hide menus anytime
                if (isLongParagraph) {
                    IconButton(
                        onClick = { forceShowMenus = !forceShowMenus },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = if (autoHideChrome) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
                            contentDescription = "Toggle Top Menus",
                            tint = studio.acc
                        )
                    }
                }

                Surface(
                    onClick = viewModel::toggleRawEnhancedRole,
                    shape = RoundedCornerShape(999.dp),
                    color = if (isEnhancedActive) studio.saveGreen.copy(alpha = 0.18f) else studio.surf,
                    border = BorderStroke(
                        1.dp,
                        if (isEnhancedActive) studio.saveGreen.copy(alpha = 0.5f) else studio.out
                    )
                ) {
                    Text(
                        text = if (isEnhancedActive) "Enhanced" else "Raw",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isEnhancedActive) studio.saveGreen else studio.txt2,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                Surface(
                    onClick = { showExportSheet = true },
                    shape = RoundedCornerShape(999.dp),
                    color = studio.acc
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Export",
                            tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Export",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            color = if (studio.isDark) Color(0xFF141B38) else Color.White
                        )
                    }
                }
            }

            // === 2. HORIZONTAL-SCROLL MODE ROW (Auto-hides on long paragraphs) ===
            AnimatedVisibility(visible = !autoHideChrome) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 14.dp, end = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WorkspaceModeChip(
                            selected = activeMode == WorkspaceMode.RECORDER,
                            label = "Recorder",
                            icon = Icons.Rounded.Mic,
                            onClick = { viewModel.switchMode(WorkspaceMode.RECORDER) }
                        )
                        WorkspaceModeChip(
                            selected = activeMode == WorkspaceMode.STAGE1_AUDIO,
                            label = "Stage 1 Audio",
                            icon = Icons.Rounded.ContentCut,
                            onClick = { viewModel.switchMode(WorkspaceMode.STAGE1_AUDIO) }
                        )
                        WorkspaceModeChip(
                            selected = activeMode == WorkspaceMode.STAGE2_SRT,
                            label = "Stage 2 SRT",
                            icon = Icons.Rounded.Subtitles,
                            onClick = { viewModel.switchMode(WorkspaceMode.STAGE2_SRT) }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(24.dp)
                            .height(38.dp)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(Color.Transparent, studio.bg)
                                )
                            )
                    )
                }
            }

            // === 3–5. ACTIVE WORKSPACE MODE CONTENT ===
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when (activeMode) {
                    WorkspaceMode.RECORDER -> RecorderModeContent(
                        viewModel = viewModel,
                        state = state,
                        hideContextStrip = autoHideChrome
                    )
                    WorkspaceMode.STAGE1_AUDIO -> Stage1AudioPanel(
                        viewModel = viewModel,
                        state = state
                    )
                    WorkspaceMode.STAGE2_SRT -> Stage2SrtPanel(
                        viewModel = viewModel,
                        state = state
                    )
                }
            }
        }

        // App-Themed Top Floating Snackbar (never blocks bottom waveform controls)
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 56.dp, start = 16.dp, end = 16.dp)
        ) { data ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = studio.pill,
                border = BorderStroke(1.dp, studio.acc.copy(alpha = 0.45f)),
                shadowElevation = 6.dp
            ) {
                Text(
                    text = data.visuals.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = studio.txt,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    }

    if (showExportSheet) {
        val projectTitle = state.project?.title ?: "Project"
        ModalBottomSheet(
            onDismissRequest = { showExportSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = studio.pill
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Export Studio Deliverables", style = MaterialTheme.typography.titleLarge, color = studio.txt)
                Text(
                    text = "Saved to Download/TKR Voice Studio/ using \"$projectTitle\"",
                    style = MaterialTheme.typography.bodySmall,
                    color = studio.txt2
                )

                Surface(
                    color = studio.surf,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, studio.out)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Adobe Podcast Enhance Round-Trip",
                            style = MaterialTheme.typography.titleSmall,
                            color = studio.txt
                        )
                        Text(
                            text = "Renders Red Cuts & Silence-Edge trims to RawMaster for external AI enhancement.",
                            style = MaterialTheme.typography.bodySmall,
                            color = studio.txt2
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    showExportSheet = false
                                    viewModel.renderAndExportStage1ForAdobeEnhance(exportAsMp3 = false)
                                },
                                enabled = state.rawMasterAsset != null || state.activeAudioAsset != null,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Export Raw WAV", maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    showExportSheet = false
                                    viewModel.renderAndExportStage1ForAdobeEnhance(exportAsMp3 = true)
                                },
                                enabled = state.rawMasterAsset != null || state.activeAudioAsset != null,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Export Raw MP3", maxLines = 1, softWrap = false)
                            }
                        }
                        Button(
                            onClick = {
                                showExportSheet = false
                                attachEnhancedLauncher.launch(arrayOf("audio/*"))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = studio.saveGreen)
                        ) {
                            Icon(
                                Icons.Rounded.UploadFile,
                                null,
                                tint = if (studio.isDark) Color(0xFF0A261A) else Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (state.enhancedMasterAsset != null) {
                                    "Replace Enhanced Master Audio"
                                } else {
                                    "Attach Enhanced Master Audio"
                                },
                                maxLines = 1,
                                softWrap = false,
                                color = if (studio.isDark) Color(0xFF0A261A) else Color.White
                            )
                        }
                    }
                }

                HorizontalDivider(color = studio.out)

                Text(
                    text = "Final Project Export (${if (isEnhancedActive) "Enhanced Master" else "Raw Master"})",
                    style = MaterialTheme.typography.labelLarge,
                    color = studio.txt
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            showExportSheet = false
                            viewModel.exportFinalMasterAudio(asMp3 = true)
                        },
                        enabled = state.activeAudioAsset != null,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
                    ) {
                        Text(
                            text = "MP3 (192k)",
                            maxLines = 1,
                            softWrap = false,
                            color = if (studio.isDark) Color(0xFF141B38) else Color.White
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            showExportSheet = false
                            viewModel.exportFinalMasterAudio(asMp3 = false)
                        },
                        enabled = state.activeAudioAsset != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("WAV (48k)", maxLines = 1, softWrap = false)
                    }
                    OutlinedButton(
                        onClick = {
                            showExportSheet = false
                            viewModel.exportFinalSrt()
                        },
                        enabled = state.stage2Cues.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(".SRT", maxLines = 1, softWrap = false)
                    }
                }

                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun WorkspaceModeChip(
    selected: Boolean,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val studio = LocalStudioColors.current
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        },
        leadingIcon = { Icon(icon, null, modifier = Modifier.size(16.dp)) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = studio.accContainer,
            selectedLabelColor = studio.acc,
            selectedLeadingIconColor = studio.acc
        )
    )
}
