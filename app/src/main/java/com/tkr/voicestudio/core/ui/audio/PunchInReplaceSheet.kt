package com.tkr.voicestudio.core.ui.audio

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import com.tkr.voicestudio.core.engine.recorder.PcmWavRecorderEngine
import com.tkr.voicestudio.core.engine.recorder.RecordedTakeResult
import com.tkr.voicestudio.core.engine.stt.SrtParserEngine
import com.tkr.voicestudio.core.engine.waveform.CutSkippingAudioPlayer
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.data.local.StudioSettingsStore
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * Shared In-Place Punch-in Replace Bottom Sheet used by both:
 * 1) Workspace Stage 1 Audio Editor (auto-shifts Cuts, Locks, Stage 1 & Stage 2 SRT cues)
 * 2) Utilities Full Audio Editor (shifts non-destructive cuts + bounded Undo snapshot)
 *
 * Match Level & Light Denoise toggles default to OFF as requested.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PunchInReplaceSheet(
    sourceAudioFile: File,
    replaceStartSec: Double,
    replaceEndSec: Double,
    tempDir: File,
    recorderEngine: PcmWavRecorderEngine,
    ffmpegEngine: FfmpegAudioEngine,
    settingsStore: StudioSettingsStore,
    onDismiss: () -> Unit,
    onCommitReplace: (replacementFile: File, replacementDurationSec: Double, matchLevel: Boolean, lightDenoise: Boolean) -> Unit
) {
    val studio = LocalStudioColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val meter by recorderEngine.meterState.collectAsState()

    val previewPlayer = remember { CutSkippingAudioPlayer(context.applicationContext) }
    val previewState by previewPlayer.state.collectAsState()

    var recordedTake by remember { mutableStateOf<RecordedTakeResult?>(null) }
    var previewMixFile by remember { mutableStateOf<File?>(null) }
    var isBuildingPreview by remember { mutableStateOf(false) }
    var isHearingBefore by remember { mutableStateOf(false) }

    // Default OFF as explicitly requested
    var matchLevel by remember { mutableStateOf(false) }
    var lightDenoise by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    val startRecordInternal = {
        scope.launch {
            localError = null
            previewPlayer.pause()
            isHearingBefore = false
            previewMixFile?.delete()
            previewMixFile = null
            recordedTake?.file?.delete()
            recordedTake = null

            val settings = settingsStore.getSnapshot()
            tempDir.mkdirs()
            val outWav = File(tempDir, "punchin_rec_${System.currentTimeMillis()}.wav")
            val res = recorderEngine.startRecording(
                outputFile = outWav,
                preferUnprocessed = settings.preferUnprocessedMic,
                requestedBitDepth = settings.recordingBitDepth,
                gainDb = settings.recordingGainDb
            )
            res.onFailure { err ->
                localError = err.message ?: "Recording စတင်မရပါ။"
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecordInternal()
        else localError = "Microphone permission လိုအပ်ပါသည်။"
    }

    // Stop "Hear Before (2s)" precisely at replaceStartSec
    LaunchedEffect(previewState.positionSec, previewState.isPlaying, isHearingBefore) {
        if (isHearingBefore && previewState.isPlaying && previewState.positionSec >= replaceStartSec - 0.02) {
            previewPlayer.pause()
            isHearingBefore = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            previewPlayer.release()
            previewMixFile?.delete()
        }
    }

    val dismissSafely = {
        scope.launch {
            if (meter.isRecording) {
                recorderEngine.discardCurrentRecording()
            }
            recordedTake?.file?.delete()
            previewMixFile?.delete()
            previewPlayer.pause()
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { dismissSafely() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = studio.pill
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Punch-in Replace",
                        style = MaterialTheme.typography.titleLarge,
                        color = studio.txt
                    )
                    Text(
                        text = "${SrtParserEngine.formatExactTimestamp(replaceStartSec)} → ${SrtParserEngine.formatExactTimestamp(replaceEndSec)} " +
                            "(${String.format(Locale.US, "%.2fs", max(0.0, replaceEndSec - replaceStartSec))})",
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.acc
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (meter.isRecording) return@OutlinedButton
                        localError = null
                        val preStart = max(0.0, replaceStartSec - 2.0)
                        isHearingBefore = true
                        previewPlayer.loadFile(sourceAudioFile, initialPositionSec = preStart, autoPlay = true)
                    },
                    enabled = !meter.isRecording && replaceStartSec > 0.1,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Rounded.Hearing, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Before 2s", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                }
            }

            // Live Meter Surface
            Surface(
                color = studio.surf,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, if (meter.isClipping) studio.cutRed else studio.out)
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
                        Text(
                            text = when {
                                meter.isRecording -> "● Recording (${meter.actualSourceName})"
                                recordedTake != null -> "Recorded Take: ${SrtParserEngine.formatExactTimestamp(recordedTake!!.durationSec)}"
                                else -> "Tap Record to capture replacement"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (meter.isRecording) studio.cutRed else studio.txt2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = SrtParserEngine.formatCompactTimestamp(
                                if (meter.isRecording) meter.elapsedSec else (recordedTake?.durationSec ?: 0.0)
                            ),
                            style = StudioTextStyles.tabularTimerLarge,
                            color = if (meter.isRecording) studio.cutRed else studio.txt
                        )
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                    ) {
                        val bars = meter.recentBars
                        if (bars.isEmpty()) return@Canvas
                        val slotW = size.width / bars.size
                        val barW = (slotW * 0.6f).coerceIn(2.dp.toPx(), 7.dp.toPx())
                        val centerY = size.height / 2f
                        val corner = CornerRadius(barW / 2f, barW / 2f)
                        bars.forEachIndexed { idx, norm ->
                            val x = idx * slotW + (slotW - barW) / 2f
                            val halfH = max(2.dp.toPx(), norm * size.height * 0.45f)
                            val c = when {
                                norm >= 0.92f -> studio.cutRed
                                norm >= 0.75f -> studio.markAmber
                                meter.isRecording -> studio.acc
                                else -> studio.txt2.copy(alpha = 0.30f)
                            }
                            drawRoundRect(c, Offset(x, centerY - halfH), Size(barW, halfH * 2f), corner)
                        }
                    }
                }
            }

            // Record / Re-record & Discard Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        previewPlayer.pause()
                        previewMixFile?.delete()
                        previewMixFile = null
                        recordedTake?.file?.delete()
                        recordedTake = null
                    },
                    enabled = recordedTake != null && !meter.isRecording,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Icon(Icons.Rounded.DeleteOutline, null, tint = if (recordedTake != null) studio.cutRed else studio.txt2, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Clear", maxLines = 1, softWrap = false, color = if (recordedTake != null) studio.cutRed else studio.txt2)
                }

                Surface(
                    onClick = {
                        if (meter.isRecording) {
                            scope.launch {
                                val res = recorderEngine.stopRecording()
                                res.onSuccess { rec ->
                                    recordedTake = rec
                                }.onFailure { err ->
                                    localError = err.message ?: "Take သိမ်းမရပါ။"
                                }
                            }
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) startRecordInternal()
                            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    shape = CircleShape,
                    color = studio.cutRed,
                    shadowElevation = 4.dp,
                    modifier = Modifier.size(62.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (meter.isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (meter.isRecording) "Stop" else "Record",
                            tint = if (studio.isDark) Color(0xFF2B0A0A) else Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                OutlinedButton(
                    onClick = {
                        val take = recordedTake ?: return@OutlinedButton
                        if (isBuildingPreview) return@OutlinedButton
                        val existingMix = previewMixFile
                        if (existingMix != null && existingMix.exists()) {
                            isHearingBefore = false
                            if (previewState.loadedFilePath == existingMix.absolutePath) {
                                previewPlayer.togglePlayPause()
                            } else {
                                previewPlayer.loadFile(existingMix, 0.0, autoPlay = true)
                            }
                        } else {
                            scope.launch {
                                localError = null
                                isBuildingPreview = true
                                val mixOut = File(tempDir, "punchin_mix_${System.currentTimeMillis()}.wav")
                                val res = ffmpegEngine.buildPunchInPreviewClip(
                                    sourceAudio = sourceAudioFile,
                                    replaceStartSec = replaceStartSec,
                                    replaceEndSec = replaceEndSec,
                                    replacementClip = take.file,
                                    previewOutFile = mixOut,
                                    tempWorkDir = tempDir,
                                    contextSec = 2.0,
                                    crossfadeSec = 0.018,
                                    matchLevel = matchLevel,
                                    lightDenoise = lightDenoise
                                )
                                isBuildingPreview = false
                                if (res.success && mixOut.exists()) {
                                    previewMixFile?.delete()
                                    previewMixFile = mixOut
                                    isHearingBefore = false
                                    previewPlayer.loadFile(mixOut, 0.0, autoPlay = true)
                                } else {
                                    localError = "Preview Mix ဖန်တီးမရပါ။"
                                }
                            }
                        }
                    },
                    enabled = recordedTake != null && !meter.isRecording && !isBuildingPreview,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    if (isBuildingPreview) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        val isPlayingMix = previewMixFile != null &&
                            previewState.loadedFilePath == previewMixFile!!.absolutePath &&
                            previewState.isPlaying
                        Icon(
                            imageVector = if (isPlayingMix) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Preview", maxLines = 1, softWrap = false)
                    }
                }
            }

            // Optional Processing Toggles (Default OFF)
            Surface(
                color = studio.surf,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, studio.out)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Match Level (RMS)", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                            Text("မူရင်းဘေးအသံနှင့် အကျယ်/အတိုး ညှိမည်", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                        }
                        Switch(
                            checked = matchLevel,
                            onCheckedChange = {
                                matchLevel = it
                                previewMixFile?.delete()
                                previewMixFile = null
                            }
                        )
                    }
                    HorizontalDivider(color = studio.out)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Light Denoise", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                            Text("Highpass 80Hz + afftdn (Enhanced အသံပေါ်အစားထိုးရန်)", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                        }
                        Switch(
                            checked = lightDenoise,
                            onCheckedChange = {
                                lightDenoise = it
                                previewMixFile?.delete()
                                previewMixFile = null
                            }
                        )
                    }
                }
            }

            if (localError != null) {
                Text(
                    text = localError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = studio.cutRed
                )
            }

            // Commit Action
            Button(
                onClick = {
                    val take = recordedTake ?: return@Button
                    previewPlayer.pause()
                    previewMixFile?.delete()
                    previewMixFile = null
                    onCommitReplace(take.file, take.durationSec, matchLevel, lightDenoise)
                },
                enabled = recordedTake != null && !meter.isRecording && !isBuildingPreview,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = studio.saveGreen,
                    disabledContainerColor = studio.out
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(
                    Icons.Rounded.Check,
                    null,
                    tint = if (recordedTake != null) (if (studio.isDark) Color(0xFF0A261A) else Color.White) else studio.txt2,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Replace with 18ms Crossfade",
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    color = if (recordedTake != null) (if (studio.isDark) Color(0xFF0A261A) else Color.White) else studio.txt2
                )
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}
