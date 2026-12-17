package com.tkr.voicestudio.core.engine.stt

import android.util.Base64
import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class GeminiSttMode {
    STAGE1_ROUGH,
    STAGE2_FINAL_SRT
}

class SttEngineException(message: String) : Exception(message)

/**
 * Zero-dependency Gemini Dynamic Model Audio STT Engine:
 * - Live fetches available generateContent Gemini models from API (supports Custom Proxy URL)
 * - Compresses audio to 32kbps mono 16kHz MP3 via FfmpegAudioEngine with 19MB payload guard
 * - Structured JSON array output with resilient timestamp & SRT fallback parser
 */
class GeminiSttEngine(
    private val ffmpegEngine: FfmpegAudioEngine
) {
    companion object {
        private const val DEFAULT_HOST = "https://generativelanguage.googleapis.com"
        private const val MAX_INLINE_AUDIO_BYTES = 19 * 1024 * 1024
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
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
            return@withContext Result.failure(SttEngineException("Gemini API Key ကို Settings တွင် အရင်ထည့်ပေးပါ။"))
        }

        val baseHost = resolveBaseHost(proxyUrl)
        val endpoint = "$baseHost/v1beta/models?key=$cleanKey"
        val request = Request.Builder().url(endpoint).get().build()

        try {
            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (body.contains("location is not supported", ignoreCase = true)) {
                        return@withContext Result.failure(
                            SttEngineException("Region ကန့်သတ်ချက်ကြောင့် ချိတ်ဆက်မရပါ။ VPN ခဏဖွင့်ပါ သို့မဟုတ် Proxy URL ထည့်ပါ။")
                        )
                    }
                    return@withContext Result.failure(
                        SttEngineException("HTTP ${resp.code}: Model list ဆွဲမရပါ။")
                    )
                }

                val root = JSONObject(body)
                val rawModels = root.optJSONArray("models") ?: return@withContext Result.success(emptyList())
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
                    if (id.startsWith("gemini-") && !id.contains("embedding", ignoreCase = true)) {
                        found.add(id)
                    }
                }

                found.sortDescending()
                Result.success(found.distinct())
            }
        } catch (e: IOException) {
            Result.failure(SttEngineException("Network Error (${e.message})။ VPN စစ်ဆေးပါ။"))
        } catch (e: Exception) {
            Result.failure(SttEngineException(e.message ?: "Model list ဖတ်မရပါ။"))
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
        onStatus: ((String) -> Unit)? = null
    ): Result<List<SttCue>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                SttEngineException("Gemini API Key မထည့်ရသေးပါ။ Settings > API Vault တွင် အရင်ထည့်ပေးပါ။")
            )
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure(SttEngineException("Audio ဖိုင်ကို ရှာမတွေ့ပါ။"))
        }

        val resolvedModel = normalizeModelId(modelId)
        tempDir.mkdirs()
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

            if (fileToSend.length() > MAX_INLINE_AUDIO_BYTES) {
                return@withContext Result.failure(
                    SttEngineException("Audio ဖိုင်အရွယ်အစား ကြီးလွန်းနေပါသည် (19MB ထက်ကျော်)။ အပိုင်းခွဲပြီး စမ်းကြည့်ပါ။")
                )
            }

            val audioBytes = fileToSend.readBytes()
            val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)

            val langHint = when (languageCode.lowercase()) {
                "my", "my-mm" -> "Burmese (Myanmar Unicode)"
                "en", "en-us" -> "English"
                else -> "the exact spoken language (Burmese/English)"
            }

            val prompt = buildPrompt(langHint, mode)
            val payload = JSONObject().apply {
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
            }

            val baseHost = resolveBaseHost(proxyUrl)
            val endpoint = "$baseHost/v1beta/models/$resolvedModel:generateContent?key=$cleanKey"

            onStatus?.invoke("Transcribing with $resolvedModel...")
            val request = Request.Builder()
                .url(endpoint)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            client.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (body.contains("location is not supported", ignoreCase = true)) {
                        return@withContext Result.failure(
                            SttEngineException("Region ကန့်သတ်ချက်ကြောင့် ချိတ်ဆက်မရပါ။ VPN ခဏဖွင့်ပါ သို့မဟုတ် Proxy URL ထည့်ပါ။")
                        )
                    }
                    val snippet = if (body.length > 260) "${body.take(260)}..." else body
                    return@withContext Result.failure(
                        SttEngineException("Gemini API Error (HTTP ${resp.code}): $snippet")
                    )
                }

                val rawText = extractCandidateText(body)
                if (rawText.isEmpty()) {
                    return@withContext Result.failure(SttEngineException("Gemini မှ စာသားရလဒ် မပြန်လာပါ။"))
                }

                val cues = parseCuesFromOutput(rawText)
                if (cues.isEmpty()) {
                    return@withContext Result.failure(
                        SttEngineException("Timestamp စာသားများကို Parse လုပ်မရပါ။ ထပ်မံစမ်းကြည့်ပါ။")
                    )
                }

                Result.success(cues)
            }
        } catch (e: IOException) {
            Result.failure(
                SttEngineException("အင်တာနက်ချိတ်ဆက်မရပါ (${e.message})။ VPN ဖွင့်ထားခြင်း ရှိ/မရှိ စစ်ဆေးပါ။")
            )
        } catch (e: Exception) {
            Result.failure(SttEngineException(e.message ?: "Gemini transcription failed."))
        } finally {
            runCatching { if (compressedMp3.exists()) compressedMp3.delete() }
        }
    }

    private fun buildPrompt(langHint: String, mode: GeminiSttMode): String {
        return when (mode) {
            GeminiSttMode.STAGE1_ROUGH -> {
                "Transcribe this audio accurately in $langHint for voice-over audio editing.\n" +
                    "Rules:\n" +
                    "1. Break into natural short spoken phrases (roughly 1.5 to 5 seconds each) so the editor can cut unwanted parts cleanly.\n" +
                    "2. Return ONLY a valid JSON array with no markdown fences and no extra explanation.\n" +
                    "3. Each element must have exact numeric seconds: {\"start\": 0.0, \"end\": 2.4, \"text\": \"...\"}.\n" +
                    "4. Keep timestamps strictly aligned with when each phrase is spoken. Include hesitations, false starts, or repeated takes as separate entries so they can be deleted."
            }
            GeminiSttMode.STAGE2_FINAL_SRT -> {
                "Generate clean, publication-ready subtitle cues in $langHint from this master voice-over audio.\n" +
                    "Rules:\n" +
                    "1. Break into comfortable reading lines (roughly 2.0 to 5.0 seconds each) aligned accurately to voice onset and offset.\n" +
                    "2. Return ONLY a valid JSON array with no markdown fences and no extra explanation.\n" +
                    "3. Each element must have exact numeric seconds: {\"start\": 0.0, \"end\": 2.8, \"text\": \"...\"}.\n" +
                    "4. Preserve natural Burmese Unicode spelling and punctuation cleanly."
            }
        }
    }

    private fun resolveBaseHost(proxyUrl: String): String {
        val cleaned = proxyUrl.trim().trimEnd('/')
        return cleaned.ifEmpty { DEFAULT_HOST }
    }

    private fun guessMimeType(fileName: String): String {
        val lower = fileName.lowercase()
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
