package com.tkr.voicestudio.core.engine.stt

import android.util.Base64
import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Zero-dependency Google Cloud Speech-to-Text REST v1 engine.
 * Automatically slices audio > 45s into 16kHz mono LINEAR16 WAV chunks via FFmpeg
 * so synchronous speech:recognize works reliably on long voice-over projects.
 */
class GoogleCloudSttEngine(
    private val ffmpegEngine: FfmpegAudioEngine
) {
    companion object {
        private const val ENDPOINT_BASE = "https://speech.googleapis.com/v1/speech:recognize"
        private const val CHUNK_DURATION_SEC = 45.0
        private const val PHRASE_MAX_SEC = 4.2
        private const val PHRASE_GAP_SPLIT_SEC = 0.75
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    suspend fun transcribeToCues(
        audioFile: File,
        apiKey: String,
        languageCode: String = "my",
        tempDir: File,
        onStatus: ((String) -> Unit)? = null
    ): Result<List<SttCue>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(
                SttEngineException("Google Cloud STT API Key မထည့်ရသေးပါ။ Settings > API Vault တွင် အရင်ထည့်ပေးပါ။")
            )
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure(SttEngineException("Audio ဖိုင်ကို ရှာမတွေ့ပါ။"))
        }

        val bcp47 = when (languageCode.lowercase()) {
            "my", "my-mm" -> "my-MM"
            "en", "en-us" -> "en-US"
            else -> languageCode
        }

        val totalDur = ffmpegEngine.probeDurationSec(audioFile.absolutePath)
        if (totalDur <= 0.0) {
            return@withContext Result.failure(SttEngineException("Audio duration စစ်မရပါ။"))
        }

        val workDir = File(tempDir, "gc_stt_${System.currentTimeMillis()}").apply { mkdirs() }
        val chunkCount = max(1, ceil(totalDur / CHUNK_DURATION_SEC).toInt())
        val allCues = mutableListOf<SttCue>()

        try {
            for (idx in 0 until chunkCount) {
                val startSec = idx * CHUNK_DURATION_SEC
                val endSec = min(totalDur, startSec + CHUNK_DURATION_SEC)
                if (endSec - startSec < 0.15) continue

                onStatus?.invoke("Google Cloud STT chunk ${idx + 1}/$chunkCount...")
                val chunkWav = File(workDir, "chunk_$idx.wav")
                val srcQ = audioFile.absolutePath.replace("\"", "\\\"")
                val outQ = chunkWav.absolutePath.replace("\"", "\\\"")
                val startStr = String.format(Locale.US, "%.3f", startSec)
                val durStr = String.format(Locale.US, "%.3f", endSec - startSec)

                val cmd = "-y -ss $startStr -t $durStr -i \"$srcQ\" -vn -ac 1 -ar 16000 -c:a pcm_s16le \"$outQ\""
                val ffRes = ffmpegEngine.execute(cmd, chunkWav.absolutePath)
                if (!ffRes.success || !chunkWav.exists()) {
                    return@withContext Result.failure(SttEngineException("Audio chunk ခွဲရာတွင် မအောင်မြင်ပါ။"))
                }

                val chunkCues = recognizeSingleChunk(
                    chunkWav = chunkWav,
                    apiKey = cleanKey,
                    bcp47Language = bcp47,
                    chunkOffsetSec = startSec,
                    chunkDurationSec = endSec - startSec
                ).getOrElse { return@withContext Result.failure(it) }

                allCues.addAll(chunkCues)
            }

            if (allCues.isEmpty()) {
                return@withContext Result.failure(SttEngineException("Google Cloud STT မှ စာသားရလဒ် မပြန်လာပါ။"))
            }

            Result.success(allCues.sortedBy { it.startSec })
        } catch (e: IOException) {
            Result.failure(SttEngineException("Network Error (${e.message})။"))
        } catch (e: Exception) {
            Result.failure(SttEngineException(e.message ?: "Google Cloud STT failed."))
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun recognizeSingleChunk(
        chunkWav: File,
        apiKey: String,
        bcp47Language: String,
        chunkOffsetSec: Double,
        chunkDurationSec: Double
    ): Result<List<SttCue>> {
        val base64Content = Base64.encodeToString(chunkWav.readBytes(), Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put(
                "config",
                JSONObject().apply {
                    put("encoding", "LINEAR16")
                    put("sampleRateHertz", 16000)
                    put("languageCode", bcp47Language)
                    put("enableAutomaticPunctuation", true)
                    put("enableWordTimeOffsets", true)
                }
            )
            put("audio", JSONObject().put("content", base64Content))
        }

        val request = Request.Builder()
            .url("$ENDPOINT_BASE?key=$apiKey")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val snippet = if (body.length > 240) "${body.take(240)}..." else body
                return Result.failure(SttEngineException("Google Cloud STT Error (HTTP ${resp.code}): $snippet"))
            }

            val root = JSONObject(body)
            val results = root.optJSONArray("results") ?: return Result.success(emptyList())
            val out = mutableListOf<SttCue>()

            for (i in 0 until results.length()) {
                val alt = results.optJSONObject(i)
                    ?.optJSONArray("alternatives")
                    ?.optJSONObject(0)
                    ?: continue

                val wordsArr = alt.optJSONArray("words")
                if (wordsArr != null && wordsArr.length() > 0) {
                    out.addAll(groupWordsIntoCues(wordsArr, chunkOffsetSec))
                } else {
                    val transcript = alt.optString("transcript").trim()
                    if (transcript.isNotEmpty()) {
                        out.add(
                            SttCue(
                                startSec = chunkOffsetSec,
                                endSec = chunkOffsetSec + max(1.0, chunkDurationSec),
                                text = transcript
                            )
                        )
                    }
                }
            }
            return Result.success(out)
        }
    }

    private fun groupWordsIntoCues(wordsArr: org.json.JSONArray, offsetSec: Double): List<SttCue> {
        val cues = mutableListOf<SttCue>()
        val buf = StringBuilder()
        var phraseStart = -1.0
        var phraseEnd = -1.0

        for (i in 0 until wordsArr.length()) {
            val w = wordsArr.optJSONObject(i) ?: continue
            val wordText = w.optString("word").trim()
            if (wordText.isEmpty()) continue

            val wStart = (SrtParserEngine.parseFlexibleTimestamp(w.optString("startTime")) ?: 0.0) + offsetSec
            val wEnd = (SrtParserEngine.parseFlexibleTimestamp(w.optString("endTime")) ?: (wStart + 0.3)) + offsetSec

            val shouldSplit = phraseStart >= 0.0 && (
                (wStart - phraseEnd) >= PHRASE_GAP_SPLIT_SEC ||
                    (wEnd - phraseStart) >= PHRASE_MAX_SEC
                )

            if (shouldSplit && buf.isNotEmpty()) {
                cues.add(SttCue(phraseStart, max(phraseStart + 0.2, phraseEnd), buf.toString().trim()))
                buf.clear()
                phraseStart = -1.0
            }

            if (phraseStart < 0.0) phraseStart = wStart
            if (buf.isNotEmpty()) buf.append(' ')
            buf.append(wordText)
            phraseEnd = max(phraseEnd, wEnd)
        }

        if (buf.isNotEmpty() && phraseStart >= 0.0) {
            cues.add(SttCue(phraseStart, max(phraseStart + 0.2, phraseEnd), buf.toString().trim()))
        }
        return cues
    }
}
