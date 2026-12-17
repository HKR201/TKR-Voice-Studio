package com.tkr.voicestudio.feature.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tkr.voicestudio.core.ui.theme.FontScalePreset
import com.tkr.voicestudio.core.ui.theme.LocalStudioColors
import com.tkr.voicestudio.core.ui.theme.StudioTextStyles
import com.tkr.voicestudio.core.ui.theme.ThemeMode
import com.tkr.voicestudio.data.local.StudioSettings
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel
) {
    val studio = LocalStudioColors.current
    val state by viewModel.uiState.collectAsState()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    var geminiKeyInput by remember { mutableStateOf("") }
    var proxyUrlInput by remember { mutableStateOf("") }
    var googleCloudKeyInput by remember { mutableStateOf("") }
    var showGeminiKey by remember { mutableStateOf(false) }
    var showGoogleKey by remember { mutableStateOf(false) }

    var micGainDb by remember { mutableFloatStateOf(state.settings.recordingGainDb) }
    var silenceDb by remember { mutableFloatStateOf(state.settings.defaultSilenceThresholdDb) }
    var silenceMinDur by remember { mutableFloatStateOf(state.settings.defaultSilenceMinDurationSec) }
    var silenceKeepGap by remember { mutableFloatStateOf(state.settings.defaultSilenceKeepGapSec) }

    LaunchedEffect(state.geminiApiKey, state.geminiProxyUrl, state.googleCloudSttKey) {
        if (geminiKeyInput.isEmpty() && state.geminiApiKey.isNotEmpty()) {
            geminiKeyInput = state.geminiApiKey
        }
        if (proxyUrlInput.isEmpty() && state.geminiProxyUrl.isNotEmpty()) {
            proxyUrlInput = state.geminiProxyUrl
        }
        if (googleCloudKeyInput.isEmpty() && state.googleCloudSttKey.isNotEmpty()) {
            googleCloudKeyInput = state.googleCloudSttKey
        }
    }

    LaunchedEffect(
        state.settings.recordingGainDb,
        state.settings.defaultSilenceThresholdDb,
        state.settings.defaultSilenceMinDurationSec,
        state.settings.defaultSilenceKeepGapSec
    ) {
        micGainDb = state.settings.recordingGainDb
        silenceDb = state.settings.defaultSilenceThresholdDb
        silenceMinDur = state.settings.defaultSilenceMinDurationSec
        silenceKeepGap = state.settings.defaultSilenceKeepGapSec
    }

    LaunchedEffect(Unit) {
        viewModel.refreshStorageStats()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(studio.bg)
            .verticalScroll(rememberScrollState())
            .padding(
                top = statusBarTop + 18.dp,
                bottom = 128.dp,
                start = 16.dp,
                end = 16.dp
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Studio Settings",
            style = MaterialTheme.typography.titleLarge,
            color = studio.txt
        )

        // === 1. ENCRYPTED API VAULT ===
        SettingsSectionCard(
            title = "Encrypted API Vault",
            subtitle = "Stored with Android Keystore AES-256-GCM",
            icon = Icons.Rounded.Key
        ) {
            OutlinedTextField(
                value = geminiKeyInput,
                onValueChange = { geminiKeyInput = it },
                label = { Text("Gemini API Key") },
                singleLine = true,
                visualTransformation = if (showGeminiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showGeminiKey = !showGeminiKey }) {
                        Icon(
                            imageVector = if (showGeminiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle visibility"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = proxyUrlInput,
                onValueChange = { proxyUrlInput = it },
                label = { Text("Custom Proxy URL (Optional)") },
                placeholder = { Text("https://your-worker.workers.dev") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = googleCloudKeyInput,
                onValueChange = { googleCloudKeyInput = it },
                label = { Text("Google Cloud STT API Key") },
                singleLine = true,
                visualTransformation = if (showGoogleKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showGoogleKey = !showGoogleKey }) {
                        Icon(
                            imageVector = if (showGoogleKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle visibility"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        viewModel.saveApiCredentials(geminiKeyInput, proxyUrlInput, googleCloudKeyInput)
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = studio.acc)
                ) {
                    Icon(Icons.Rounded.Save, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Save Vault",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        color = if (studio.isDark) Color(0xFF141B38) else Color.White
                    )
                }

                OutlinedButton(
                    onClick = { viewModel.fetchLiveGeminiModels(geminiKeyInput, proxyUrlInput) },
                    enabled = !state.isFetchingModels,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (state.isFetchingModels) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Fetch Models",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(2.dp))
            Text(
                text = "Active Gemini Model (${state.settings.geminiModel})",
                style = MaterialTheme.typography.labelMedium,
                color = studio.txt2
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.settings.cachedGeminiModels.take(24).forEach { modelId ->
                    FilterChip(
                        selected = state.settings.geminiModel == modelId,
                        onClick = { viewModel.selectGeminiModel(modelId) },
                        label = {
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = studio.accContainer,
                            selectedLabelColor = studio.acc
                        )
                    )
                }
            }

            Text(
                text = "Default STT Provider & Language",
                style = MaterialTheme.typography.labelMedium,
                color = studio.txt2
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = state.settings.defaultSttProvider == StudioSettings.STT_PROVIDER_GEMINI,
                    onClick = { viewModel.setDefaultSttProvider(StudioSettings.STT_PROVIDER_GEMINI) },
                    label = { Text("Gemini STT", maxLines = 1, softWrap = false) }
                )
                FilterChip(
                    selected = state.settings.defaultSttProvider == StudioSettings.STT_PROVIDER_GOOGLE_CLOUD,
                    onClick = { viewModel.setDefaultSttProvider(StudioSettings.STT_PROVIDER_GOOGLE_CLOUD) },
                    label = { Text("Google Cloud STT", maxLines = 1, softWrap = false) }
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("my" to "Burmese (my)", "en" to "English (en)", "auto" to "Auto").forEach { (code, label) ->
                    FilterChip(
                        selected = state.settings.defaultSttLanguage == code,
                        onClick = { viewModel.setDefaultSttLanguage(code) },
                        label = { Text(label, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }

        // === 2. RECORDING & SILENCE DEFAULTS ===
        SettingsSectionCard(
            title = "Recording & Silence Defaults",
            subtitle = "Applied to new projects (overridable inside Workspace)",
            icon = Icons.Rounded.Tune
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Prefer UNPROCESSED Mic", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                    Text(
                        "OFF = Standard MIC (loud like RecForge). ON = Raw quiet mic (use Gain Boost below).",
                        style = MaterialTheme.typography.bodySmall,
                        color = studio.txt2
                    )
                }
                Switch(
                    checked = state.settings.preferUnprocessedMic,
                    onCheckedChange = {
                        viewModel.setRecordingDefaults(state.settings.recordingBitDepth, it)
                    }
                )
            }

            // Mic Input Gain Boost (+0 to +24 dB with soft-limiter)
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Mic Input Gain Boost", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                    Text(
                        text = String.format(Locale.US, "+%.0f dB", micGainDb),
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.acc
                    )
                }
                Slider(
                    value = micGainDb,
                    onValueChange = { micGainDb = it },
                    onValueChangeFinished = { viewModel.setRecordingGainDb(micGainDb) },
                    valueRange = 0f..24f
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("48kHz PCM WAV Bit Depth", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = state.settings.recordingBitDepth == 16,
                        onClick = { viewModel.setRecordingDefaults(16, state.settings.preferUnprocessedMic) },
                        label = { Text("16-bit (Standard)", maxLines = 1, softWrap = false) }
                    )
                    FilterChip(
                        selected = state.settings.recordingBitDepth == 24,
                        onClick = { viewModel.setRecordingDefaults(24, state.settings.preferUnprocessedMic) },
                        label = { Text("24-bit (Studio)", maxLines = 1, softWrap = false) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Keep Raw Takes on Complete", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                    Text("Default toggle state in Completion dialog", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                }
                Switch(
                    checked = state.settings.keepRawTakesByDefault,
                    onCheckedChange = viewModel::setKeepRawTakesDefault
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Silence Threshold", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                    Text(
                        text = String.format(Locale.US, "%.0f dB", silenceDb),
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.acc
                    )
                }
                Slider(
                    value = silenceDb,
                    onValueChange = { silenceDb = it },
                    onValueChangeFinished = { viewModel.setSilenceDefaults(silenceDb, silenceMinDur, silenceKeepGap) },
                    valueRange = -55f..-18f
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Min Silence Duration", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                    Text(
                        text = String.format(Locale.US, "%.2fs", silenceMinDur),
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.acc
                    )
                }
                Slider(
                    value = silenceMinDur,
                    onValueChange = { silenceMinDur = it },
                    onValueChangeFinished = { viewModel.setSilenceDefaults(silenceDb, silenceMinDur, silenceKeepGap) },
                    valueRange = 0.15f..1.20f
                )
            }

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Silence Keep-Gap Buffer", style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                    Text(
                        text = String.format(Locale.US, "%.2fs", silenceKeepGap),
                        style = StudioTextStyles.tabularTimestamp,
                        color = studio.acc
                    )
                }
                Slider(
                    value = silenceKeepGap,
                    onValueChange = { silenceKeepGap = it },
                    onValueChangeFinished = { viewModel.setSilenceDefaults(silenceDb, silenceMinDur, silenceKeepGap) },
                    valueRange = 0.04f..0.40f
                )
            }
        }

        // === 3. DISPLAY, THEME & MYANMAR FONT SCALING ===
        SettingsSectionCard(
            title = "Display & Reading Comfort",
            subtitle = "Studio Indigo Palette + Dynamic Myanmar Unicode Scaling",
            icon = Icons.Rounded.Palette
        ) {
            Text("Theme Mode", style = MaterialTheme.typography.labelMedium, color = studio.txt2)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ThemeMode.entries.forEach { mode ->
                    val label = when (mode) {
                        ThemeMode.SYSTEM -> "Auto"
                        ThemeMode.LIGHT -> "Light"
                        ThemeMode.DARK -> "Dark"
                    }
                    FilterChip(
                        selected = state.settings.themeMode == mode,
                        onClick = { viewModel.setThemeMode(mode) },
                        label = { Text(label, maxLines = 1, softWrap = false) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = studio.accContainer,
                            selectedLabelColor = studio.acc
                        )
                    )
                }
            }

            Text("Text Size Scale", style = MaterialTheme.typography.labelMedium, color = studio.txt2)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FontScalePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.settings.fontScalePreset == preset,
                        onClick = { viewModel.setFontScalePreset(preset) },
                        label = { Text("${preset.label} (${preset.scale}x)", maxLines = 1, softWrap = false) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = studio.accContainer,
                            selectedLabelColor = studio.acc
                        )
                    )
                }
            }
        }

        // === 4. STORAGE & CACHE ===
        SettingsSectionCard(
            title = "Storage & Export Directory",
            subtitle = "Public exports save to Download/TKR Voice Studio/",
            icon = Icons.Rounded.Storage
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Internal Studio Storage", style = MaterialTheme.typography.bodyMedium, color = studio.txt)
                Text(
                    text = state.totalStorageMb,
                    style = StudioTextStyles.tabularTimerLarge,
                    color = studio.acc
                )
            }
            OutlinedButton(
                onClick = viewModel::clearUtilityTempCache,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.CleaningServices, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Clear Utility Cache", maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    val studio = LocalStudioColors.current
    Surface(
        color = studio.surf,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, studio.out)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(icon, null, tint = studio.acc, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = studio.txt)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = studio.txt2)
                }
            }
            content()
        }
    }
}
