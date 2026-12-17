package com.tkr.voicestudio.feature.hub

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tkr.voicestudio.core.service.AudioJobCoordinator
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.feature.workspace.WorkspaceScreen
import kotlinx.coroutines.delay

enum class HubTab(val label: String, val icon: ImageVector) {
    PROJECTS("Projects", Icons.Rounded.Folder),
    UTILITIES("Utilities", Icons.Rounded.Build),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

private val StudioEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)

@Composable
fun StudioRootScreen(
    onExitApp: () -> Unit,
    hubViewModel: HubViewModel = viewModel(),
    utilitiesViewModel: UtilitiesViewModel = viewModel(),
    settingsViewModel: SettingsViewModel = viewModel()
) {
    val studio = LocalStudioColors.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var currentTab by remember { mutableStateOf(HubTab.PROJECTS) }
    var activeUtilityTool by remember { mutableStateOf<UtilityToolId?>(null) }
    var activeWorkspaceProjectId by remember { mutableStateOf<String?>(null) }

    var showNewProjectSheet by remember { mutableStateOf(false) }
    var filterMenuExpanded by remember { mutableStateOf(false) }

    // Home Exit Guard ("Tap again to exit" for 2000ms)
    var showExitPrompt by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val hubState by hubViewModel.uiState.collectAsState()
    val utilitiesState by utilitiesViewModel.uiState.collectAsState()
    val settingsState by settingsViewModel.uiState.collectAsState()
    val backgroundJob by AudioJobCoordinator.state.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(hubState.statusMessage) {
        hubState.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            hubViewModel.clearStatusMessage()
        }
    }
    LaunchedEffect(utilitiesState.statusMessage) {
        utilitiesState.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            utilitiesViewModel.clearStatusMessage()
        }
    }
    LaunchedEffect(settingsState.statusMessage) {
        settingsState.statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            settingsViewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(showExitPrompt) {
        if (showExitPrompt) {
            delay(2000L)
            showExitPrompt = false
        }
    }

    // === MANDATORY DETERMINISTIC BACK-STACK RULES ===
    BackHandler(enabled = true) {
        when {
            // 1. Overlays First
            showNewProjectSheet -> showNewProjectSheet = false
            filterMenuExpanded -> filterMenuExpanded = false
            hubState.managingCompleted != null -> hubViewModel.closeCompletedManageSheet()

            // 2. Parent Return
            activeWorkspaceProjectId != null -> activeWorkspaceProjectId = null
            currentTab == HubTab.UTILITIES && activeUtilityTool != null -> {
                utilitiesViewModel.pauseQuickCutPlayer()
                activeUtilityTool = null
            }

            // 3. Home Fallback
            currentTab != HubTab.PROJECTS -> currentTab = HubTab.PROJECTS

            // 4. Home Exit Guard (2000ms window)
            else -> {
                val now = System.currentTimeMillis()
                if (showExitPrompt && (now - lastBackPressMs) <= 2000L) {
                    onExitApp()
                } else {
                    lastBackPressMs = now
                    showExitPrompt = true
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
    ) {
        if (activeWorkspaceProjectId != null) {
            // Layer 2: Dedicated Full-Screen Workspace Route (hides Layer 1 nav chrome)
            WorkspaceScreen(
                projectId = activeWorkspaceProjectId!!,
                onBack = { activeWorkspaceProjectId = null }
            )
        } else {
            // Layer 1: Top-Level Dedicated Pages
            when (currentTab) {
                HubTab.PROJECTS -> ProjectsHomeScreen(
                    viewModel = hubViewModel,
                    filterMenuExpanded = filterMenuExpanded,
                    onFilterMenuExpandedChange = { filterMenuExpanded = it },
                    onOpenWorkspace = { projectId -> activeWorkspaceProjectId = projectId }
                )
                HubTab.UTILITIES -> UtilitiesScreen(
                    viewModel = utilitiesViewModel,
                    activeTool = activeUtilityTool,
                    onSelectTool = { activeUtilityTool = it },
                    onOpenProjectInWorkspace = { projectId ->
                        activeUtilityTool = null
                        activeWorkspaceProjectId = projectId
                    }
                )
                HubTab.SETTINGS -> SettingsScreen(
                    viewModel = settingsViewModel
                )
            }

            // Bottom 96dp Gradient Scrim matching Canvas Color
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(navBottom + 96.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, studio.bg.copy(alpha = 0.88f), studio.bg)
                        )
                    )
            )

            // Bottom Floating Island Dock (Island Nav Bar + Detached 52dp + FAB)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = navBottom + 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FloatingIslandNavBar(
                    currentTab = currentTab,
                    onSelectTab = { selected ->
                        if (selected != HubTab.UTILITIES && activeUtilityTool != null) {
                            utilitiesViewModel.pauseQuickCutPlayer()
                        }
                        currentTab = selected
                    },
                    modifier = Modifier.weight(1f)
                )

                // Detached Circular + FAB (52dp) in Primary Accent
                Surface(
                    onClick = { showNewProjectSheet = true },
                    modifier = Modifier.size(52.dp),
                    shape = CircleShape,
                    color = studio.acc,
                    shadowElevation = 6.dp
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "New Voice Project",
                            tint = if (studio.isDark) Color(0xFF141B38) else Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }

            // Floating Confirm Exit Prompt ("Tap again to exit", centered above Island Dock)
            AnimatedVisibility(
                visible = showExitPrompt,
                enter = fadeIn(tween(220, easing = StudioEase)) +
                    slideInVertically(tween(220, easing = StudioEase)) { it / 2 },
                exit = fadeOut(tween(220, easing = StudioEase)) +
                    slideOutVertically(tween(220, easing = StudioEase)) { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = navBottom + 84.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = studio.pill,
                    border = BorderStroke(1.dp, studio.out),
                    shadowElevation = 6.dp
                ) {
                    Text(
                        text = "Tap again to exit",
                        style = MaterialTheme.typography.labelLarge,
                        color = studio.txt,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // Global Foreground-Service Background Job Progress Banner
        AnimatedVisibility(
            visible = backgroundJob.isRunning,
            enter = fadeIn(tween(200)) + slideInVertically { -it },
            exit = fadeOut(tween(200)) + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 42.dp, start = 16.dp, end = 16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = studio.pill,
                border = BorderStroke(1.dp, studio.acc.copy(alpha = 0.4f)),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = backgroundJob.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = studio.txt,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = backgroundJob.statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = studio.txt2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { AudioJobCoordinator.cancelActiveJob() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.Close, "Cancel Job", tint = studio.cutRed, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (backgroundJob.indeterminate) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = studio.acc
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { backgroundJob.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = studio.acc
                        )
                    }
                }
            }
        }

        // Shared Snackbar Host positioned above Floating Island Dock
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = navBottom + 78.dp, start = 16.dp, end = 16.dp)
        )
    }

    if (showNewProjectSheet) {
        NewProjectBottomSheet(
            viewModel = hubViewModel,
            onDismiss = { showNewProjectSheet = false },
            onProjectCreated = { createdId ->
                currentTab = HubTab.PROJECTS
                activeWorkspaceProjectId = createdId
            }
        )
    }
}

@Composable
private fun FloatingIslandNavBar(
    currentTab: HubTab,
    onSelectTab: (HubTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val studio = LocalStudioColors.current
    val tabs = HubTab.entries
    val selectedIdx = tabs.indexOf(currentTab).coerceAtLeast(0)

    Surface(
        modifier = modifier.height(58.dp),
        shape = RoundedCornerShape(999.dp),
        color = studio.pill,
        border = BorderStroke(1.dp, studio.out),
        shadowElevation = 6.dp
    ) {
        // Measure bounded width FIRST before applying horizontalScroll to inner Box
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val safeWidth = if (constraints.hasBoundedWidth) maxWidth else 270.dp
            val itemWidth = maxOf(safeWidth / tabs.size, 84.dp)
            val pillOffsetX by animateDpAsState(
                targetValue = itemWidth * selectedIdx,
                animationSpec = tween(durationMillis = 260, easing = StudioEase),
                label = "activeNavPillOffset"
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(rememberScrollState())
            ) {
                // Animated Sliding Active Pill
                Box(
                    modifier = Modifier
                        .offset(x = pillOffsetX)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(studio.accContainer)
                )

                Row(
                    modifier = Modifier.fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEach { tab ->
                        val isSelected = tab == currentTab
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.18f else 1.0f,
                            animationSpec = tween(durationMillis = 260, easing = StudioEase),
                            label = "navIconScale_${tab.name}"
                        )
                        val iconLiftY by animateDpAsState(
                            targetValue = if (isSelected) (-1).dp else 0.dp,
                            animationSpec = tween(durationMillis = 260, easing = StudioEase),
                            label = "navIconLift_${tab.name}"
                        )

                        Row(
                            modifier = Modifier
                                .width(itemWidth)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { onSelectTab(tab) }
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (isSelected) studio.acc else studio.txt2,
                                modifier = Modifier
                                    .size(19.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                        translationY = iconLiftY.toPx()
                                    }
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected) studio.acc else studio.txt2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
