package com.tkr.voicestudio.feature.hub

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tkr.voicestudio.TkrVoiceStudioApp
import com.tkr.voicestudio.core.ui.theme.FontScalePreset
import com.tkr.voicestudio.core.ui.theme.ThemeMode
import com.tkr.voicestudio.data.local.StudioSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

data class SettingsUiState(
    val settings: StudioSettings = StudioSettings(),
    val geminiApiKey: String = "",
    val geminiProxyUrl: String = "",
    val googleCloudSttKey: String = "",
    val isFetchingModels: Boolean = false,
    val totalStorageMb: String = "0.0 MB",
    val statusMessage: String? = null
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TkrVoiceStudioApp
    private val vault = app.secureVault
    private val settingsStore = app.settingsStore
    private val storage = app.storageManager
    private val geminiStt = app.geminiSttEngine

    private val _geminiApiKey = MutableStateFlow("")
    private val _geminiProxyUrl = MutableStateFlow("")
    private val _googleCloudKey = MutableStateFlow("")
    private val _isFetchingModels = MutableStateFlow(false)
    private val _totalStorageMb = MutableStateFlow("0.0 MB")
    private val _statusMessage = MutableStateFlow<String?>(null)

    private val vaultState = combine(
        _geminiApiKey,
        _geminiProxyUrl,
        _googleCloudKey
    ) { gemKey, proxy, gcKey ->
        Triple(gemKey, proxy, gcKey)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsStore.settingsFlow,
        vaultState,
        _isFetchingModels,
        _totalStorageMb,
        _statusMessage
    ) { settings, secrets, fetching, storageMb, msg ->
        SettingsUiState(
            settings = settings,
            geminiApiKey = secrets.first,
            geminiProxyUrl = secrets.second,
            googleCloudSttKey = secrets.third,
            isFetchingModels = fetching,
            totalStorageMb = storageMb,
            statusMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    init {
        loadVaultSecrets()
        refreshStorageStats()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun loadVaultSecrets() {
        viewModelScope.launch {
            _geminiApiKey.value = vault.getGeminiApiKey()
            _geminiProxyUrl.value = vault.getGeminiProxyUrl()
            _googleCloudKey.value = vault.getGoogleCloudSttKey()
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = storage.totalStorageUsedBytes()
            val mb = String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            _totalStorageMb.value = mb
        }
    }

    fun saveApiCredentials(
        geminiKey: String,
        proxyUrl: String,
        googleCloudKey: String
    ) {
        viewModelScope.launch {
            vault.saveGeminiApiKey(geminiKey)
            vault.saveGeminiProxyUrl(proxyUrl)
            vault.saveGoogleCloudSttKey(googleCloudKey)
            _geminiApiKey.value = geminiKey.trim()
            _geminiProxyUrl.value = proxyUrl.trim()
            _googleCloudKey.value = googleCloudKey.trim()
            _statusMessage.value = "API Credentials ကို Android Keystore ဖြင့် Encrypt သိမ်းပြီးပါပြီ။"
        }
    }

    fun fetchLiveGeminiModels(
        currentKeyInput: String,
        currentProxyInput: String
    ) {
        viewModelScope.launch {
            _isFetchingModels.value = true
            val keyToUse = currentKeyInput.trim().ifEmpty { vault.getGeminiApiKey() }
            val proxyToUse = currentProxyInput.trim().ifEmpty { vault.getGeminiProxyUrl() }

            if (currentKeyInput.trim().isNotEmpty()) {
                vault.saveGeminiApiKey(keyToUse)
                _geminiApiKey.value = keyToUse
            }
            if (currentProxyInput.trim() != _geminiProxyUrl.value) {
                vault.saveGeminiProxyUrl(proxyToUse)
                _geminiProxyUrl.value = proxyToUse
            }

            val res = geminiStt.fetchAvailableModels(apiKey = keyToUse, proxyUrl = proxyToUse)
            _isFetchingModels.value = false

            res.onSuccess { models ->
                if (models.isEmpty()) {
                    _statusMessage.value = "generateContent ရသည့် Gemini model မတွေ့ပါ။"
                } else {
                    settingsStore.saveCachedGeminiModels(models)
                    val current = settingsStore.getSnapshot().geminiModel
                    if (current !in models) {
                        val preferred = models.firstOrNull { it.contains("flash-lite") }
                            ?: models.firstOrNull { it.contains("flash") }
                            ?: models.first()
                        settingsStore.setGeminiModel(preferred)
                    }
                    _statusMessage.value = "Audio-ready Gemini Models (${models.size}) ခု ဆွဲယူပြီးပါပြီ။"
                }
            }.onFailure { err ->
                _statusMessage.value = err.message ?: "Model list ဆွဲမရပါ။"
            }
        }
    }

    fun selectGeminiModel(modelId: String) {
        viewModelScope.launch {
            settingsStore.setGeminiModel(modelId)
            _statusMessage.value = "Active Gemini Model: $modelId"
        }
    }

    fun setDefaultSttProvider(provider: String) {
        viewModelScope.launch { settingsStore.setDefaultSttProvider(provider) }
    }

    fun setDefaultSttLanguage(langCode: String) {
        viewModelScope.launch { settingsStore.setDefaultSttLanguage(langCode) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsStore.setThemeMode(mode) }
    }

    fun setFontScalePreset(preset: FontScalePreset) {
        viewModelScope.launch { settingsStore.setFontScalePreset(preset) }
    }

    fun setRecordingDefaults(bitDepth: Int, preferUnprocessed: Boolean) {
        viewModelScope.launch { settingsStore.setRecordingDefaults(bitDepth, preferUnprocessed) }
    }

    fun setRecordingGainDb(gainDb: Float) {
        viewModelScope.launch { settingsStore.setRecordingGainDb(gainDb) }
    }

    fun setSilenceDefaults(thresholdDb: Float, minDurationSec: Float, keepGapSec: Float) {
        viewModelScope.launch { settingsStore.setSilenceDefaults(thresholdDb, minDurationSec, keepGapSec) }
    }

    fun setKeepRawTakesDefault(keep: Boolean) {
        viewModelScope.launch { settingsStore.setKeepRawTakesDefault(keep) }
    }

    fun clearUtilityTempCache() {
        viewModelScope.launch {
            val freed = storage.clearUtilityTemp()
            settingsStore.clearAllUtilityPaths()
            refreshStorageStats()
            withContext(Dispatchers.Main) {
                val mb = String.format(Locale.US, "%.2f MB", freed / (1024.0 * 1024.0))
                _statusMessage.value = "Utility Temp Cache ရှင်းလင်းပြီး ($mb)။"
            }
        }
    }
}
