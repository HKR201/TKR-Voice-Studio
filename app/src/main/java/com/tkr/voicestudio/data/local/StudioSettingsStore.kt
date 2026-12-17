package com.tkr.voicestudio.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tkr.voicestudio.core.ui.theme.FontScalePreset
import com.tkr.voicestudio.core.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.studioDataStore by preferencesDataStore(name = "tkr_voice_studio_settings")

data class StudioSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val fontScalePreset: FontScalePreset = FontScalePreset.MEDIUM,
    val geminiModel: String = DEFAULT_GEMINI_MODEL,
    val cachedGeminiModels: List<String> = DEFAULT_GEMINI_PRESETS,
    val defaultSttProvider: String = STT_PROVIDER_GEMINI,
    val defaultSttLanguage: String = "my",
    val defaultSilenceThresholdDb: Float = -35f,
    val defaultSilenceMinDurationSec: Float = 0.28f,
    val defaultSilenceKeepGapSec: Float = 0.15f,
    val recordingBitDepth: Int = 16,
    val preferUnprocessedMic: Boolean = false,
    val recordingGainDb: Float = 0f,
    val keepRawTakesByDefault: Boolean = false
) {
    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        val DEFAULT_GEMINI_PRESETS = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-pro"
        )
        const val STT_PROVIDER_GEMINI = "GEMINI"
        const val STT_PROVIDER_GOOGLE_CLOUD = "GOOGLE_CLOUD"
    }
}

data class UtilityPersistentFiles(
    val quickCutPath: String = "",
    val mergePaths: List<String> = emptyList(),
    val convertPath: String = "",
    val normalizePath: String = "",
    val videoExtractPath: String = ""
)

class StudioSettingsStore(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FONT_SCALE = stringPreferencesKey("font_scale")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val CACHED_GEMINI_MODELS = stringPreferencesKey("cached_gemini_models")
        val DEFAULT_STT_PROVIDER = stringPreferencesKey("default_stt_provider")
        val DEFAULT_STT_LANGUAGE = stringPreferencesKey("default_stt_language")
        val DEFAULT_SILENCE_DB = floatPreferencesKey("default_silence_db")
        val DEFAULT_SILENCE_MIN_DUR = floatPreferencesKey("default_silence_min_dur")
        val DEFAULT_SILENCE_KEEP_GAP = floatPreferencesKey("default_silence_keep_gap")
        val RECORDING_BIT_DEPTH = intPreferencesKey("recording_bit_depth")
        val PREFER_UNPROCESSED_MIC = booleanPreferencesKey("prefer_unprocessed_mic")
        val RECORDING_GAIN_DB = floatPreferencesKey("recording_gain_db")
        val KEEP_RAW_TAKES_DEFAULT = booleanPreferencesKey("keep_raw_takes_default")

        val UTIL_QUICK_CUT = stringPreferencesKey("util_quick_cut_path")
        val UTIL_MERGE_LIST = stringPreferencesKey("util_merge_paths")
        val UTIL_CONVERT = stringPreferencesKey("util_convert_path")
        val UTIL_NORMALIZE = stringPreferencesKey("util_normalize_path")
        val UTIL_VIDEO_EXTRACT = stringPreferencesKey("util_video_extract_path")
    }

    val settingsFlow: Flow<StudioSettings> = context.studioDataStore.data.map { prefs ->
        val theme = runCatching {
            ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)

        val fontScale = runCatching {
            FontScalePreset.valueOf(prefs[Keys.FONT_SCALE] ?: FontScalePreset.MEDIUM.name)
        }.getOrDefault(FontScalePreset.MEDIUM)

        val cachedModels = prefs[Keys.CACHED_GEMINI_MODELS]
            ?.split("\n")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }
            ?: StudioSettings.DEFAULT_GEMINI_PRESETS

        StudioSettings(
            themeMode = theme,
            fontScalePreset = fontScale,
            geminiModel = prefs[Keys.GEMINI_MODEL]?.takeIf { it.isNotBlank() }
                ?: StudioSettings.DEFAULT_GEMINI_MODEL,
            cachedGeminiModels = cachedModels,
            defaultSttProvider = prefs[Keys.DEFAULT_STT_PROVIDER]
                ?: StudioSettings.STT_PROVIDER_GEMINI,
            defaultSttLanguage = prefs[Keys.DEFAULT_STT_LANGUAGE] ?: "my",
            defaultSilenceThresholdDb = prefs[Keys.DEFAULT_SILENCE_DB] ?: -35f,
            defaultSilenceMinDurationSec = prefs[Keys.DEFAULT_SILENCE_MIN_DUR] ?: 0.28f,
            defaultSilenceKeepGapSec = prefs[Keys.DEFAULT_SILENCE_KEEP_GAP] ?: 0.15f,
            recordingBitDepth = prefs[Keys.RECORDING_BIT_DEPTH] ?: 16,
            preferUnprocessedMic = prefs[Keys.PREFER_UNPROCESSED_MIC] ?: false,
            recordingGainDb = (prefs[Keys.RECORDING_GAIN_DB] ?: 0f).coerceIn(0f, 24f),
            keepRawTakesByDefault = prefs[Keys.KEEP_RAW_TAKES_DEFAULT] ?: false
        )
    }

    val utilityFilesFlow: Flow<UtilityPersistentFiles> = context.studioDataStore.data.map { prefs ->
        UtilityPersistentFiles(
            quickCutPath = prefs[Keys.UTIL_QUICK_CUT] ?: "",
            mergePaths = prefs[Keys.UTIL_MERGE_LIST]
                ?.split("\n")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList(),
            convertPath = prefs[Keys.UTIL_CONVERT] ?: "",
            normalizePath = prefs[Keys.UTIL_NORMALIZE] ?: "",
            videoExtractPath = prefs[Keys.UTIL_VIDEO_EXTRACT] ?: ""
        )
    }

    suspend fun getSnapshot(): StudioSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.studioDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setFontScalePreset(preset: FontScalePreset) {
        context.studioDataStore.edit { it[Keys.FONT_SCALE] = preset.name }
    }

    suspend fun setGeminiModel(modelId: String) {
        val normalized = modelId.trim().removePrefix("models/")
        if (normalized.isNotEmpty()) {
            context.studioDataStore.edit { it[Keys.GEMINI_MODEL] = normalized }
        }
    }

    suspend fun saveCachedGeminiModels(models: List<String>) {
        val cleaned = models.map { it.trim().removePrefix("models/") }.filter { it.isNotEmpty() }.distinct()
        if (cleaned.isNotEmpty()) {
            context.studioDataStore.edit { it[Keys.CACHED_GEMINI_MODELS] = cleaned.joinToString("\n") }
        }
    }

    suspend fun setDefaultSttProvider(provider: String) {
        context.studioDataStore.edit { it[Keys.DEFAULT_STT_PROVIDER] = provider }
    }

    suspend fun setDefaultSttLanguage(langCode: String) {
        context.studioDataStore.edit { it[Keys.DEFAULT_STT_LANGUAGE] = langCode }
    }

    suspend fun setSilenceDefaults(thresholdDb: Float, minDurationSec: Float, keepGapSec: Float) {
        context.studioDataStore.edit {
            it[Keys.DEFAULT_SILENCE_DB] = thresholdDb
            it[Keys.DEFAULT_SILENCE_MIN_DUR] = minDurationSec
            it[Keys.DEFAULT_SILENCE_KEEP_GAP] = keepGapSec
        }
    }

    suspend fun setRecordingDefaults(bitDepth: Int, preferUnprocessed: Boolean, gainDb: Float? = null) {
        context.studioDataStore.edit {
            it[Keys.RECORDING_BIT_DEPTH] = if (bitDepth == 24) 24 else 16
            it[Keys.PREFER_UNPROCESSED_MIC] = preferUnprocessed
            if (gainDb != null) {
                it[Keys.RECORDING_GAIN_DB] = gainDb.coerceIn(0f, 24f)
            }
        }
    }

    suspend fun setRecordingGainDb(gainDb: Float) {
        context.studioDataStore.edit {
            it[Keys.RECORDING_GAIN_DB] = gainDb.coerceIn(0f, 24f)
        }
    }

    suspend fun setKeepRawTakesDefault(keep: Boolean) {
        context.studioDataStore.edit { it[Keys.KEEP_RAW_TAKES_DEFAULT] = keep }
    }

    suspend fun setUtilityQuickCutPath(path: String) {
        context.studioDataStore.edit { it[Keys.UTIL_QUICK_CUT] = path }
    }

    suspend fun setUtilityMergePaths(paths: List<String>) {
        context.studioDataStore.edit { it[Keys.UTIL_MERGE_LIST] = paths.joinToString("\n") }
    }

    suspend fun setUtilityConvertPath(path: String) {
        context.studioDataStore.edit { it[Keys.UTIL_CONVERT] = path }
    }

    suspend fun setUtilityNormalizePath(path: String) {
        context.studioDataStore.edit { it[Keys.UTIL_NORMALIZE] = path }
    }

    suspend fun setUtilityVideoExtractPath(path: String) {
        context.studioDataStore.edit { it[Keys.UTIL_VIDEO_EXTRACT] = path }
    }

    suspend fun clearAllUtilityPaths() {
        context.studioDataStore.edit {
            it.remove(Keys.UTIL_QUICK_CUT)
            it.remove(Keys.UTIL_MERGE_LIST)
            it.remove(Keys.UTIL_CONVERT)
            it.remove(Keys.UTIL_NORMALIZE)
            it.remove(Keys.UTIL_VIDEO_EXTRACT)
        }
    }
}
