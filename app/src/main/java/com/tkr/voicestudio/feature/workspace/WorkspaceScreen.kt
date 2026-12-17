package com.tkr.voicestudio.feature.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.data.local.db.WorkspaceMode

/**
 * Phase 3B Compile-Ready Layer 2 Unified Split-Stage Workspace Shell.
 * Replaced in Phase 4 with full Recorder, Stage 1 Interactive Waveform, and Stage 2 Dual-STT SRT Workspace.
 */
@Composable
fun WorkspaceScreen(
    projectId: String,
    onBack: () -> Unit
) {
    val studio = LocalStudioColors.current
    val app = LocalContext.current.applicationContext as TkrVoiceStudioApp
    val project by app.projectRepository.observeProject(projectId).collectAsState(initial = null)

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var activeMode by remember(project?.activeMode) {
        mutableStateOf(project?.activeMode ?: WorkspaceMode.RECORDER)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
            .padding(top = statusTop + 6.dp, bottom = navBottom)
    ) {
        // Persistent Workspace Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = studio.txt)
            }
            Text(
                text = project?.title ?: "Loading Workspace...",
                style = MaterialTheme.typography.titleMedium,
                color = studio.txt,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        // Mode Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = activeMode == WorkspaceMode.RECORDER,
                onClick = { activeMode = WorkspaceMode.RECORDER },
                label = { Text("Recorder") }
            )
            FilterChip(
                selected = activeMode == WorkspaceMode.STAGE1_AUDIO,
                onClick = { activeMode = WorkspaceMode.STAGE1_AUDIO },
                label = { Text("Stage 1 Audio") }
            )
            FilterChip(
                selected = activeMode == WorkspaceMode.STAGE2_SRT,
                onClick = { activeMode = WorkspaceMode.STAGE2_SRT },
                label = { Text("Stage 2 SRT") }
            )
        }

        // Split-Stage Top Display Slot
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = studio.surf,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, studio.out),
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Unified Split-Stage Workspace ($activeMode)",
                        style = MaterialTheme.typography.titleMedium,
                        color = studio.txt
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Phase 4 တွင် Recorder Teleprompter, Stage 1 Interactive Waveform & Stage 2 SRT Editor အပြည့်အစုံ ချိတ်ဆက်ပါမည်။",
                        style = MaterialTheme.typography.bodyMedium,
                        color = studio.txt2
                    )
                }
            }
        }
    }
}
