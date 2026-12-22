package com.tkr.voicestudio.core.engine.stt

import android.util.Base64
import com.tkr.voicestudio.core.engine.audio.AudioTimeRange
import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class GeminiSttMode {
    STAGE1_ROUGH,
    STAGE2_FINAL_SRT
}

class SttEngineException(message: String) : Exception(message)

/**
 * Zero-dependency Gemini Dynamic Model Audio STT Engine:
 * - Batch silence-aware auto-chunking (~2 min chunks) for long recordings (>2.5 min)
 * - Sequential requests with 4.5s RPM cooldown + HTTP 503/429 retry + automatic fallback models
 * - Disk chunk cache in tempDir so interrupted runs resume cleanly from the failed chunk
 * - Returns full merged & offset-aligned cues once all chunks finish
 */
class GeminiSttEngine(
    private val ffmpegEngine: FfmpegAudioEngine
) {
    companion object {
        private const val DEFAULT_HOST = "https://generativelanguage.googleapis.com"
        private const val MAX_INLINE_AUDIO_BYTES = 19 * 1024 * 1024
        private const val SINGLE_SHOT_MAX_SEC = 150.0
        private const val MAX_TRANSIENT_RETRIES = 2
        private const val MAX_MODELS_TO_TRY = 3
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val EXCLUDED_MODEL_KEYWORDS = listOf(
            "embedding",
            "nano-banana",
            "imagen",
            "veo",
            "robotics",
            "tts",
            "image",
            "aqa",
            "gemma",
            "computer-use",
            "deep-research"
        )
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun normalizeModelId(raw: String, fallback: String = "gemini-2.5-flash"): String {
        val cleaned = raw.trim().removePrefix("models/")
        return cleaned.ifEmpty { fallback }
    }

    suspend fun fetchAvailableModels(
        apiKey: String,
        proxyUrl: String = ""
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure<List<String>>(
                SttEngineException("Gemini API Key ကို Settings တွင် အရင်ထည့်ပေးပါ။")
            )
        }

        val baseHost = resolveBaseHost(proxyUrl)
        val endpoint = "$baseHost/v1beta/models?key=$cleanKey"
        val request = Request.Builder().url(endpoint).get().build()

        try {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (body.contains("location is not supported", ignoreCase = true)) {
                        return@withContext Result.failure<List<String>>(
                            SttEngineException("Region ကန့်သတ်ချက်ကြောင့် ချိတ်ဆက်မရပါ။ VPN ခဏဖွင့်ပါ သို့မဟုတ် Proxy URL ထည့်ပါ။")
                        )
                    }
                    return@withContext Result.failure<List<String>>(
                        SttEngineException("HTTP ${resp.code}: Model list ဆွဲမရပါ။")
                    )
                }

                val root = JSONObject(body)
                val rawModels = root.optJSONArray("models")
                    ?: return@withContext Result.success(emptyList())
                val found = mutableListOf<String>()

                for (i in 0 until rawModels.length()) {
                    val item = rawModels.optJSONObject(i) ?: continue
                    val name = item.optString("name")
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    var supportsGen = false
                    if (methods != null) {
                        for (m in 0 until methods.length()) {
                            if (methods.optString(m) == "generateContent") {
                                supportsGen = true
                                break
                            }
                        }
                    }
                    if (!supportsGen) continue

                    val id = normalizeModelId(name, "")
                    val lower = id.lowercase(Locale.US)
                    val isExcluded = EXCLUDED_MODEL_KEYWORDS.any { lower.contains(it) }
                    if (lower.startsWith("gemini-") && !isExcluded) {
                        found.add(id)
                    }
                }

                val prioritized = found.distinct().sortedWith(
                    compareBy<String> { modelSortTier(it) }.thenByDescending { it }
                )
                Result.success(prioritized)
            }
        } catch (e: IOException) {
            Result.failure(SttEngineException("Network Error (${e.message})။ VPN စစ်ဆေးပါ။"))
        } catch (e: Exception) {
            Result.failure(SttEngineException(e.message ?: "Model list ဖတ်မရပါ။"))
        }
    }

    private fun modelSortTier(id: String): Int {
        val lower = id.lowercase(Locale.US)
        return when {
            lower.contains("transcribe") -> 0
            lower.contains("flash-lite") -> 1
            lower.contains("flash") && !lower.contains("preview") -> 2
            lower.contains("flash") -> 3
            lower.contains("pro") && !lower.contains("preview") -> 4
            else -> 5
        }
    }

    suspend fun transcribeToCues(
        audioFile: File,
        apiKey: String,
        modelId: String,
        proxyUrl: String = "",
        languageCode: String = "my",
        mode: GeminiSttMode = GeminiSttMode.STAGE1_ROUGH,
        tempDir: File,
        fallbackModels: List<String> = emptyList(),
        targetChunkSec: Double = 120.0,
        chunkCooldownMs: Long = 4500L,
        onStatus: ((String) -> Unit)? = null
    ): Result<List<SttCue>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure<List<SttCue>>(
                SttEngineException("Gemini API Key မထည့်ရသေးပါ။ Settings > API Vault တွင် အရင်ထည့်ပေးပါ။")
            )
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure<List<SttCue>>(
                SttEngineException("Audio ဖိုင်ကို ရှာမတွေ့ပါ။")
            )
        }

        val resolvedPrimary = normalizeModelId(modelId)
        val modelsToTry = buildModelOrder(resolvedPrimary, fallbackModels)
        val baseHost = resolveBaseHost(proxyUrl)
        val langHint = when (languageCode.lowercase(Locale.US)) {
            "my", "my-mm" -> "Burmese (Myanmar Unicode)"
            "en", "en-us" -> "English"
            else -> "the exact spoken language (Burmese/English)"
        }

        tempDir.mkdirs()

        try {
            val totalDurSec = ffmpegEngine.probeDurationSec(audioFile.absolutePath)

            // Fast path: audio <= 2.5 minutes -> single request
            if (totalDurSec <= SINGLE_SHOT_MAX_SEC) {
                val compressedMp3 = File(tempDir, "gem_stt_${System.currentTimeMillis()}.mp3")
                try {
                    onStatus?.invoke("Compressing audio (32kbps MP3)...")
                    val ffRes = ffmpegEngine.compressForGeminiStt(audioFile, compressedMp3)
                    val fileToSend: File
                    val mimeType: String
                    if (ffRes.success && compressedMp3.exists() && compressedMp3.length() > 0L) {
                        fileToSend = compressedMp3
                        mimeType = "audio/mpeg"
                    } else {
                        fileToSend = audioFile
                        mimeType = guessMimeType(audioFile.name)
                    }
                    return@withContext transcribeSingleAudioChunk(
                        fileToSend = fileToSend,
                        mimeType = mimeType,
                        chunkDurationSec = totalDurSec,
                        cleanKey = cleanKey,
                        baseHost = baseHost,
                        modelsToTry = modelsToTry,
                        langHint = langHint,
                        mode = mode,
                        labelPrefix = "",
                        onStatus = onStatus
                    )
                } finally {
                    runCatching { if (compressedMp3.exists()) compressedMp3.delete() }
                }
            }

            // Batch Auto-Chunking path (> 2.5 min): silence-aware ~2-min chunks with resume cache
            val cacheKey = "${audioFile.name.hashCode()}_${audioFile.length()}_${mode.name}_${targetChunkSec.roundToInt()}"
            val cacheDir = File(tempDir, "gem_batch_$cacheKey").apply { mkdirs() }
            val manifestFile = File(cacheDir, "manifest.json")

            val chunks: List<AudioTimeRange> = loadCachedManifest(manifestFile, totalDurSec) ?: run {
                onStatus?.invoke("Finding natural pauses for ~2 min split...")
                val silences = ffmpegEngine.detectSilences(
                    audioFile = audioFile,
                    thresholdDb = -32f,
                    minDurationSec = 0.25f
                ).getOrDefault(emptyList())
                val computed = ffmpegEngine.computeSmartSplitPoints(
                    totalDurationSec = totalDurSec,
                    detectedSilences = silences,
                    targetChunkSec = targetChunkSec,
                    searchWindowSec = 22.0
                )
                saveCachedManifest(manifestFile, totalDurSec, computed)
                computed
            }

            if (chunks.isEmpty()) {
                return@withContext Result.failure<List<SttCue>>(
                    SttEngineException("Audio ဖိုင်ကို အပိုင်းခွဲမရပါ။")
                )
            }

            val allShiftedCues = mutableListOf<SttCue>()

            for (idx in chunks.indices) {
                val range = chunks[idx]
                val chunkNum = idx + 1
                val chunkCacheJson = File(cacheDir, "chunk_${idx.toString().padStart(3, '0')}.json")
                val cachedChunkCues = loadCachedChunkCues(chunkCacheJson)

                if (cachedChunkCues != null) {
                    onStatus?.invoke("Chunk $chunkNum/${chunks.size} (Cached)")
                    allShiftedCues.addAll(cachedChunkCues)
                    continue
                }

                val chunkMp3 = File(cacheDir, "tmp_chunk_$idx.mp3")
                try {
                    onStatus?.invoke("Chunk $chunkNum/${chunks.size}: Slicing audio...")
                    val sliceRes = ffmpegEngine.extractChunkMp3(
                        sourceAudio = audioFile,
                        startSec = range.startSec,
                        endSec = range.endSec,
                        outputMp3 = chunkMp3
                    )
                    if (!sliceRes.success || !chunkMp3.exists() || chunkMp3.length() == 0L) {
                        return@withContext Result.failure<List<SttCue>>(
                            SttEngineException("Chunk $chunkNum/${chunks.size} အသံခွဲမရပါ။")
                        )
                    }

                    val chunkRes = transcribeSingleAudioChunk(
                        fileToSend = chunkMp3,
                        mimeType = "audio/mpeg",
                        chunkDurationSec = range.durationSec,
                        cleanKey = cleanKey,
                        baseHost = baseHost,
                        modelsToTry = modelsToTry,
                        langHint = langHint,
                        mode = mode,
                        labelPrefix = "Chunk $chunkNum/${chunks.size}: ",
                        onStatus = onStatus
                    )

                    if (chunkRes.isFailure) {
                        val errMsg = chunkRes.exceptionOrNull()?.message ?: "Transcription failed."
                        return@withContext Result.failure<List<SttCue>>(
                            SttEngineException(
                                "Chunk $chunkNum/${chunks.size} တွင် ရပ်သွားပါသည် ($errMsg)။ " +
                                    "အရင် ${chunkNum - 1} ပိုင်းကို သိမ်းထားပြီးဖြစ်၍ ပြန်နှိပ်ပါက ဤနေရာမှ ဆက်ပြေးပါမည်။"
                            )
                        )
                    }

                    val localCues = chunkRes.getOrDefault(emptyList())
                    val shifted = localCues.mapNotNull { cue ->
                        val localStart = cue.startSec.coerceIn(0.0, range.durationSec)
                        val localEnd = cue.endSec.coerceIn(localStart, range.durationSec)
                        val absStart = range.startSec + localStart
                        val absEnd = max(absStart + 0.1, range.startSec + localEnd)
                        if (cue.text.isBlank()) null else SttCue(absStart, min(totalDurSec, absEnd), cue.text.trim())
                    }

                    saveCachedChunkCues(chunkCacheJson, shifted)
                    allShiftedCues.addAll(shifted)
                } finally {
                    runCatching { if (chunkMp3.exists()) chunkMp3.delete() }
                }

                // Cooldown before next uncached chunk to avoid RPM rate-limits (429)
                val nextIndex = idx + 1
                if (nextIndex < chunks.size && chunkCooldownMs > 0L) {
                    val nextCached = File(cacheDir, "chunk_${nextIndex.toString().padStart(3, '0')}.json").exists()
                    if (!nextCached) {
                        val waitSec = String.format(Locale.US, "%.1f", chunkCooldownMs / 1000.0)
                        onStatus?.invoke("Chunk $chunkNum/${chunks.size} done • Cooling down ${waitSec}s...")
                        delay(chunkCooldownMs)
                    }
                }
            }

            // Full run succeeded: clear resume cache
            runCatching { cacheDir.deleteRecursively() }

            val merged = mergeChunkCues(allShiftedCues)
            if (merged.isEmpty()) {
                Result.failure(SttEngineException("စာတန်းထိုး စာသားရလဒ် မတွေ့ပါ။"))
            } else {
                Result.success(merged)
            }
        } catch (e: IOException) {
            Result.failure(
                SttEngineException("အင်တာနက်ချိတ်ဆက်မရပါ (${e.message})။ VPN ဖွင့်ထားခြင်း ရှိ/မရှိ စစ်ဆေးပါ။")
            )
        } catch (e: Exception) {
            Result.failure(SttEngineException(e.message ?: "Gemini transcription failed."))
        }
    }

    private suspend fun transcribeSingleAudioChunk(
        fileToSend: File,
        mimeType: String,
        chunkDurationSec: Double,
        cleanKey: String,
        baseHost: String,
        modelsToTry: List<String>,
        langHint: String,
        mode: GeminiSttMode,
        labelPrefix: String,
        onStatus: ((String) -> Unit)?
    ): Result<List<SttCue>> {
        if (fileToSend.length() > MAX_INLINE_AUDIO_BYTES) {
            return Result.failure(
                SttEngineException("Audio ဖိုင်အရွယ်အစား ကြီးလွန်းနေပါသည် (19MB ထက်ကျော်)။")
            )
        }

        val audioBytes = fileToSend.readBytes()
        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val prompt = buildPrompt(langHint, mode, chunkDurationSec)

        val payloadStr = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray()
                            .put(JSONObject().put("text", prompt))
                            .put(
                                JSONObject().put(
                                    "inline_data",
                                    JSONObject()
                                        .put("mime_type", mimeType)
                                        .put("data", base64Audio)
                                )
                            )
                    )
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.1)
                    .put("responseMimeType", "application/json")
            )
        }.toString()

        var lastErrorMsg = "Gemini transcription failed."

        for (modelIdx in modelsToTry.indices) {
            val activeModel = modelsToTry[modelIdx]
            val endpoint = "$baseHost/v1beta/models/$activeModel:generateContent?key=$cleanKey"
            var moveToNextModel = false

            for (attempt in 0..MAX_TRANSIENT_RETRIES) {
                onStatus?.invoke(
                    if (attempt == 0) "${labelPrefix}$activeModel..."
                    else "${labelPrefix}Retry $activeModel ($attempt/$MAX_TRANSIENT_RETRIES)..."
                )

                val request = Request.Builder()
                    .url(endpoint)
                    .post(payloadStr.toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                var retryHttpCode: Int? = null
                var hardFailure: SttEngineException? = null
                var parsedSuccess: List<SttCue>? = null

                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val isTransient = resp.code == 503 || resp.code == 429 || resp.code == 500
                        if (body.contains("location is not supported", ignoreCase = true)) {
                            hardFailure = SttEngineException(
                                "Region ကန့်သတ်ချက်ကြောင့် ချိတ်ဆက်မရပါ။ VPN ခဏဖွင့်ပါ သို့မဟုတ် Proxy URL ထည့်ပါ။"
                            )
                        } else if (isTransient && attempt < MAX_TRANSIENT_RETRIES) {
                            retryHttpCode = resp.code
                        } else if (isTransient) {
                            lastErrorMsg = "$activeModel လူသုံးများနေပါသည် (HTTP ${resp.code})"
                            moveToNextModel = true
                        } else if (resp.code == 404 && modelIdx < modelsToTry.lastIndex) {
                            lastErrorMsg = "$activeModel မတွေ့ပါ (HTTP 404)"
                            moveToNextModel = true
                        } else {
                            val snippet = if (body.length > 220) "${body.take(220)}..." else body
                            hardFailure = SttEngineException("Gemini API Error (HTTP ${resp.code}): $snippet")
                        }
                        return@use
                    }

                    val rawText = extractCandidateText(body)
                    if (rawText.isEmpty()) {
                        if (attempt < MAX_TRANSIENT_RETRIES) {
                            retryHttpCode = 200
                        } else {
                            lastErrorMsg = "Gemini မှ စာသားရလဒ် မပြန်လာပါ။"
                            moveToNextModel = true
                        }
                        return@use
                    }

                    val cues = parseCuesFromOutput(rawText)
                    if (cues.isEmpty()) {
                        if (attempt < MAX_TRANSIENT_RETRIES) {
                            retryHttpCode = 200
                        } else {
                            lastErrorMsg = "Timestamp JSON ကို Parse လုပ်မရပါ။"
                            moveToNextModel = true
                        }
                        return@use
                    }

                    parsedSuccess = cues
                }

                if (parsedSuccess != null) {
                    return Result.success(parsedSuccess)
                }
                if (hardFailure != null) {
                    return Result.failure(hardFailure)
                }
                if (moveToNextModel) {
                    break
                }
                if (retryHttpCode != null) {
                    val waitMs = if (retryHttpCode == 429) (attempt + 1) * 5000L else (attempt + 1) * 3000L
                    onStatus?.invoke("${labelPrefix}Busy (HTTP $retryHttpCode), waiting ${waitMs / 1000}s...")
                    delay(waitMs)
                }
            }

            if (modelIdx < modelsToTry.lastIndex) {
                onStatus?.invoke("${labelPrefix}Switching fallback -> ${modelsToTry[modelIdx + 1]}...")
                delay(1500L)
            }
        }

        return Result.failure(
            SttEngineException("$lastErrorMsg။ ခဏနေမှပြန်စမ်းပါ သို့မဟုတ် Settings တွင် အခြား model ပြောင်းရွေးပါ။")
        )
    }

    private fun buildModelOrder(primary: String, fallbacks: List<String>): List<String> {
        val cleanFallbacks = fallbacks
            .map { normalizeModelId(it, "") }
            .filter { id ->
                val lower = id.lowercase(Locale.US)
                lower.startsWith("gemini-") &&
                    id != primary &&
                    EXCLUDED_MODEL_KEYWORDS.none { lower.contains(it) }
            }
            .distinct()
            .sortedBy { modelSortTier(it) }

        return (listOf(primary) + cleanFallbacks).take(MAX_MODELS_TO_TRY)
    }

    private fun buildPrompt(langHint: String, mode: GeminiSttMode, chunkDurationSec: Double): String {
        val durLine = if (chunkDurationSec > 0.0) {
            "This audio clip is ${String.format(Locale.US, "%.1f", chunkDurationSec)} seconds long. Timestamps start at 0.0 and must stay within 0.0 to ${String.format(Locale.US, "%.1f", chunkDurationSec)}.\n"
        } else {
            ""
        }

        return when (mode) {
            GeminiSttMode.STAGE1_ROUGH -> {
                "Transcribe this audio accurately in $langHint for voice-over audio editing.\n" +
                    durLine +
                    "Rules:\n" +
                    "1. Break into natural short spoken phrases (roughly 1.5 to 5 seconds each) so the editor can cut unwanted parts cleanly.\n" +
                    "2. Return ONLY a valid JSON array with no markdown fences and no extra explanation.\n" +
                    "3. Each element must have exact numeric seconds: {\"start\": 0.0, \"end\": 2.4, \"text\": \"...\"}.\n" +
                    "4. Keep timestamps strictly aligned with when each phrase is spoken. Include hesitations, false starts, or repeated takes as separate entries so they can be deleted."
            }
            GeminiSttMode.STAGE2_FINAL_SRT -> {
                "Generate clean, publication-ready subtitle cues in $langHint from this master voice-over audio.\n" +
                    durLine +
                    "Rules:\n" +
                    "1. Break into comfortable reading lines (roughly 2.0 to 5.0 seconds each) aligned accurately to voice onset and offset.\n" +
                    "2. Return ONLY a valid JSON array with no markdown fences and no extra explanation.\n" +
                    "3. Each element must have exact numeric seconds: {\"start\": 0.0, \"end\": 2.8, \"text\": \"...\"}.\n" +
                    "4. Preserve natural Burmese Unicode spelling and punctuation cleanly."
            }
        }
    }

    private fun mergeChunkCues(rawCues: List<SttCue>): List<SttCue> {
        val sorted = rawCues.filter { it.text.isNotBlank() }.sortedBy { it.startSec }
        if (sorted.size <= 1) return sorted

        val merged = mutableListOf<SttCue>()
        for (cue in sorted) {
            if (merged.isEmpty()) {
                merged.add(cue)
                continue
            }
            val prev = merged.last()
            if (cue.startSec < prev.endSec) {
                val overlap = prev.endSec - cue.startSec
                if (overlap <= 0.6 && cue.startSec > prev.startSec + 0.15) {
                    merged[merged.lastIndex] = prev.copy(endSec = cue.startSec - 0.01)
                    merged.add(cue)
                } else {
                    val clampedStart = prev.endSec + 0.01
                    if (cue.endSec > clampedStart + 0.08) {
                        merged.add(cue.copy(startSec = clampedStart))
                    }
                }
            } else {
                merged.add(cue)
            }
        }
        return merged
    }

    private fun saveCachedManifest(file: File, totalDurSec: Double, chunks: List<AudioTimeRange>) {
        runCatching {
            val arr = JSONArray()
            chunks.forEach {
                arr.put(JSONObject().put("start", it.startSec).put("end", it.endSec))
            }
            file.writeText(JSONObject().put("totalDur", totalDurSec).put("chunks", arr).toString())
        }
    }

    private fun loadCachedManifest(file: File, expectedDurSec: Double): List<AudioTimeRange>? {
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText())
            val savedDur = obj.optDouble("totalDur", -1.0)
            if (abs(savedDur - expectedDurSec) > 1.0) return null
            val arr = obj.optJSONArray("chunks") ?: return null
            buildList {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    add(AudioTimeRange(c.optDouble("start"), c.optDouble("end")))
                }
            }.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun saveCachedChunkCues(file: File, cues: List<SttCue>) {
        runCatching {
            val arr = JSONArray()
            cues.forEach {
                arr.put(JSONObject().put("start", it.startSec).put("end", it.endSec).put("text", it.text))
            }
            file.writeText(arr.toString())
        }
    }

    private fun loadCachedChunkCues(file: File): List<SttCue>? {
        if (!file.exists()) return null
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(SttCue(o.optDouble("start"), o.optDouble("end"), o.optString("text")))
                }
            }
        }.getOrNull()
    }

    private fun resolveBaseHost(proxyUrl: String): String {
        val cleaned = proxyUrl.trim().trimEnd('/')
        return cleaned.ifEmpty { DEFAULT_HOST }
    }

    private fun guessMimeType(fileName: String): String {
        val lower = fileName.lowercase(Locale.US)
        return when {
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".m4a") || lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".ogg") || lower.endsWith(".opus") -> "audio/ogg"
            lower.endsWith(".flac") -> "audio/flac"
            else -> "audio/mpeg"
        }
    }

    private fun extractCandidateText(responseBody: String): String {
        return runCatching {
            val root = JSONObject(responseBody)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val content = candidates.optJSONObject(0)?.optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
                if (partText.isNotEmpty()) sb.append(partText)
            }
            sb.toString().trim()
        }.getOrDefault("")
    }

    private fun parseCuesFromOutput(rawText: String): List<SttCue> {
        val cleaned = rawText
            .trim()
            .replace(Regex("""^```[a-zA-Z]*\s*"""), "")
            .replace(Regex("""\s*```$"""), "")
            .trim()

        val startIdx = cleaned.indexOf('[')
        val endIdx = cleaned.lastIndexOf(']')
        if (startIdx >= 0 && endIdx > startIdx) {
            runCatching {
                val arr = JSONArray(cleaned.substring(startIdx, endIdx + 1))
                val out = mutableListOf<SttCue>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val text = item.optString("text").trim()
                    if (text.isEmpty()) continue
                    val startVal = item.opt("start") ?: item.opt("start_sec")
                    val endVal = item.opt("end") ?: item.opt("end_sec")
                    val start = SrtParserEngine.parseFlexibleTimestamp(startVal) ?: continue
                    val end = SrtParserEngine.parseFlexibleTimestamp(endVal)
                    val safeEnd = if (end != null && end > start) end else start + 1.5
                    out.add(SttCue(startSec = start, endSec = safeEnd, text = text))
                }
                if (out.isNotEmpty()) {
                    return out.sortedBy { it.startSec }
                }
            }
        }

        return SrtParserEngine.parseSrt(cleaned)
    }
}
