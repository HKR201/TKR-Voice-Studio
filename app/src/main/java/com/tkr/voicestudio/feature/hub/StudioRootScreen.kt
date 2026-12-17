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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.material3.SnackbarDuration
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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch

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
    val scope = rememberCoroutineScope()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val tabs = HubTab.entries
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { tabs.size })
    val currentTab = tabs[pagerState.currentPage]

    var activeUtilityTool by remember { mutableStateOf<UtilityToolId?>(null) }
    var activeWorkspaceProjectId by remember { mutableStateOf<String?>(null) }

    var showNewProjectSheet by remember { mutableStateOf(false) }
    var filterMenuExpanded by remember { mutableStateOf(false) }

    var showExitPrompt by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }

    val hubState by hubViewModel.uiState.collectAsState()
    val utilitiesState by utilitiesViewModel.uiState.collectAsState()
    val settingsState by settingsViewModel.uiState.collectAsState()
    val backgroundJob by AudioJobCoordinator.state.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(pagerState.currentPage) {
        if (tabs[pagerState.currentPage] != HubTab.UTILITIES && activeUtilityTool != null) {
            utilitiesViewModel.pauseQuickCutPlayer()
        }
    }

    LaunchedEffect(hubState.statusMessage) {
        hubState.statusMessage?.let { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            hubViewModel.clearStatusMessage()
        }
    }
    LaunchedEffect(utilitiesState.statusMessage) {
        utilitiesState.statusMessage?.let { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            utilitiesViewModel.clearStatusMessage()
        }
    }
    LaunchedEffect(settingsState.statusMessage) {
        settingsState.statusMessage?.let { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            settingsViewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(showExitPrompt) {
        if (showExitPrompt) {
            delay(2000L)
            showExitPrompt = false
        }
    }

    BackHandler(enabled = true) {
        when {
            showNewProjectSheet -> showNewProjectSheet = false
            filterMenuExpanded -> filterMenuExpanded = false
            hubState.managingCompleted != null -> hubViewModel.closeCompletedManageSheet()
            activeWorkspaceProjectId != null -> activeWorkspaceProjectId = null
            currentTab == HubTab.UTILITIES && activeUtilityTool != null -> {
                utilitiesViewModel.pauseQuickCutPlayer()
                activeUtilityTool = null
            }
            currentTab != HubTab.PROJECTS -> {
                scope.launch { pagerState.animateScrollToPage(0) }
            }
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
            WorkspaceScreen(
                projectId = activeWorkspaceProjectId!!,
                onBack = { activeWorkspaceProjectId = null }
            )
        } else {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = activeUtilityTool == null,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                when (tabs[page]) {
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
            }

            if (currentTab != HubTab.PROJECTS) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(statusTop + 26.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(studio.bg, studio.bg.copy(alpha = 0.92f), Color.Transparent)
                            )
                        )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(navBottom + 96.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, studio.bg.copy(alpha = 0.90f), studio.bg)
                        )
                    )
            )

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
                        val idx = tabs.indexOf(selected)
                        if (idx >= 0) {
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        }
                    },
                    modifier = Modifier.weight(1f)
                )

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
                .padding(top = statusTop + 10.dp, start = 16.dp, end = 16.dp)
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
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = studio.acc)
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

        // App-Themed Hub Snackbar matching Studio Indigo Light/Dark
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = navBottom + 80.dp, start = 16.dp, end = 16.dp)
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

    if (showNewProjectSheet) {
        NewProjectBottomSheet(
            viewModel = hubViewModel,
            onDismiss = { showNewProjectSheet = false },
            onProjectCreated = { createdId ->
                scope.launch { pagerState.scrollToPage(0) }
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
        modifier = modifier.height(56.dp),
        shape = RoundedCornerShape(999.dp),
        color = studio.pill,
        border = BorderStroke(1.dp, studio.out),
        shadowElevation = 6.dp
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
        ) {
            val safeWidth = if (constraints.hasBoundedWidth) maxWidth else 270.dp
            val itemWidth = safeWidth / tabs.size
            val pillOffsetX by animateDpAsState(
                targetValue = itemWidth * selectedIdx,
                animationSpec = tween(durationMillis = 260, easing = StudioEase),
                label = "activeNavPillOffset"
            )

            Box(
                modifier = Modifier
                    .offset(x = pillOffsetX)
                    .width(itemWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(studio.accContainer)
            )

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val isSelected = tab == currentTab
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.15f else 1.0f,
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
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelectTab(tab) }
                            )
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = if (isSelected) studio.acc else studio.txt2,
                            modifier = Modifier
                                .size(17.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                    translationY = iconLiftY.toPx()
                                }
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) studio.acc else studio.txt2,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
