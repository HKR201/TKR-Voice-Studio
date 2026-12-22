package com.tkr.voicestudio.core.engine.audio

import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class FfmpegRunResult(
    val success: Boolean,
    val cancelled: Boolean,
    val outputPath: String,
    val logs: String,
    val elapsedMs: Long
)

data class AudioTimeRange(
    val startSec: Double,
    val endSec: Double
) {
    val durationSec: Double get() = max(0.0, endSec - startSec)
}

data class AudioProbeInfo(
    val durationSec: Double = 0.0,
    val sampleRate: Int = 48000,
    val channels: Int = 2,
    val codec: String = "unknown"
)

/**
 * Zero-dependency FFmpeg audio engine powered by com.antonkarpenko:ffmpeg-kit-audio.
 * Serialized with a coroutine Mutex to prevent overlapping native FFmpegKit sessions.
 */
class FfmpegAudioEngine {

    private val executionMutex = Mutex()

    companion object {
        private const val CROSSFADE_SEC = 0.015
        private const val LARGE_CONCAT_FADE_SEC = 0.012
        private const val MAX_DIRECT_ACROSSFADE_INPUTS = 24
        private val SILENCE_START_REGEX = Regex("""silence_start:\s*([0-9]+(?:\.[0-9]+)?)""")
        private val SILENCE_END_REGEX = Regex("""silence_end:\s*([0-9]+(?:\.[0-9]+)?)""")
        private val MEAN_VOLUME_REGEX = Regex("""mean_volume:\s*(-?[0-9]+(?:\.[0-9]+)?)\s*dB""")
    }

    suspend fun execute(
        command: String,
        expectedOutputPath: String = "",
        totalDurationSec: Double = 0.0,
        onProgress: ((Float) -> Unit)? = null,
        onLog: ((String) -> Unit)? = null
    ): FfmpegRunResult = executionMutex.withLock {
        withContext(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            val logBuffer = StringBuilder()

            suspendCancellableCoroutine { cont ->
                val session = FFmpegKit.executeAsync(
                    command,
                    { completedSession ->
                        val elapsed = System.currentTimeMillis() - startMs
                        val rc = completedSession.returnCode
                        val success = ReturnCode.isSuccess(rc)
                        val cancelled = ReturnCode.isCancel(rc)
                        if (success) onProgress?.invoke(1f)

                        if (cont.isActive) {
                            cont.resume(
                                FfmpegRunResult(
                                    success = success,
                                    cancelled = cancelled,
                                    outputPath = expectedOutputPath,
                                    logs = logBuffer.toString(),
                                    elapsedMs = elapsed
                                )
                            )
                        }
                    },
                    { log ->
                        val msg = log.message
                        if (!msg.isNullOrEmpty()) {
                            logBuffer.append(msg)
                            onLog?.invoke(msg)
                        }
                    },
                    { stats ->
                        if (totalDurationSec > 0.0) {
                            val timeMs = stats.time.toDouble()
                            val p = (timeMs / (totalDurationSec * 1000.0)).toFloat().coerceIn(0f, 0.99f)
                            onProgress?.invoke(p)
                        }
                    }
                )

                cont.invokeOnCancellation {
                    runCatching { FFmpegKit.cancel(session.sessionId) }
                }
            }
        }
    }

    suspend fun probeAudioInfo(filePath: String): AudioProbeInfo = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) return@withContext AudioProbeInfo()

        runCatching {
            val session = FFprobeKit.getMediaInformation(filePath)
            val info = session.mediaInformation
            val duration = info?.duration?.toDoubleOrNull() ?: 0.0
            val audioStream = info?.streams?.firstOrNull { it.type.equals("audio", ignoreCase = true) }
            val sr = audioStream?.sampleRate?.toIntOrNull() ?: 48000
            val ch = when {
                audioStream?.channelLayout?.contains("mono", ignoreCase = true) == true -> 1
                else -> 2
            }
            val codec = audioStream?.codec ?: "unknown"
            AudioProbeInfo(durationSec = duration, sampleRate = sr, channels = ch, codec = codec)
        }.getOrDefault(AudioProbeInfo())
    }

    suspend fun probeDurationSec(filePath: String): Double = probeAudioInfo(filePath).durationSec

    fun cancelAll() {
        runCatching { FFmpegKit.cancel() }
    }

    // === 1. STITCH ORDERED TAKES WITH 15ms TRIANGULAR MICRO-CROSSFADE (NO AUTO-TRIM) ===
    suspend fun stitchTakesWithCrossfade(
        inputFiles: List<File>,
        outputWavFile: File,
        tempWorkDir: File,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        val validInputs = inputFiles.filter { it.exists() && it.length() > 44L }
        if (validInputs.isEmpty()) {
            return FfmpegRunResult(false, false, outputWavFile.absolutePath, "No valid audio takes to stitch.", 0L)
        }
        outputWavFile.parentFile?.mkdirs()

        var totalDur = 0.0
        for (f in validInputs) totalDur += probeDurationSec(f.absolutePath)

        if (validInputs.size == 1) {
            val cmd = "-y -i ${q(validInputs[0].absolutePath)} -vn -ar 48000 -ac 2 -c:a pcm_s16le ${q(outputWavFile.absolutePath)}"
            return execute(cmd, outputWavFile.absolutePath, totalDur, onProgress)
        }

        if (validInputs.size <= MAX_DIRECT_ACROSSFADE_INPUTS) {
            val inputsArg = validInputs.joinToString(" ") { "-i ${q(it.absolutePath)}" }
            val filterParts = mutableListOf<String>()
            for (i in validInputs.indices) {
                filterParts.add("[$i:a]aformat=sample_rates=48000:channel_layouts=stereo[a$i]")
            }
            var prevLabel = "[a0]"
            for (i in 1 until validInputs.size) {
                val outLabel = if (i == validInputs.lastIndex) "[aout]" else "[m$i]"
                filterParts.add("${prevLabel}[a$i]acrossfade=d=$CROSSFADE_SEC:c1=tri:c2=tri$outLabel")
                prevLabel = outLabel
            }
            val filterComplex = filterParts.joinToString(";")
            val cmd = "-y $inputsArg -filter_complex ${q(filterComplex)} -map \"[aout]\" -ar 48000 -ac 2 -c:a pcm_s16le ${q(outputWavFile.absolutePath)}"
            return execute(cmd, outputWavFile.absolutePath, totalDur, onProgress)
        }

        return concatLargeSegmentList(validInputs, outputWavFile, tempWorkDir, onProgress)
    }

    // === 2. SILENCE DETECTION (FFmpeg silencedetect) ===
    suspend fun detectSilences(
        audioFile: File,
        thresholdDb: Float = -35f,
        minDurationSec: Float = 0.28f
    ): Result<List<AudioTimeRange>> {
        if (!audioFile.exists()) return Result.failure(IllegalArgumentException("Audio file missing."))
        val totalDur = probeDurationSec(audioFile.absolutePath)
        val dbStr = String.format(Locale.US, "%.1f", thresholdDb)
        val durStr = String.format(Locale.US, "%.2f", minDurationSec)

        val cmd = "-i ${q(audioFile.absolutePath)} -af silencedetect=n=${dbStr}dB:d=$durStr -f null -"
        val res = execute(cmd, "", totalDur)
        if (!res.success && !res.logs.contains("silence_start")) {
            return Result.failure(IllegalStateException("Silence detection failed:\n${res.logs.takeLast(300)}"))
        }

        val ranges = mutableListOf<AudioTimeRange>()
        var currentStart: Double? = null

        for (line in res.logs.lines()) {
            val startMatch = SILENCE_START_REGEX.find(line)
            if (startMatch != null) {
                currentStart = startMatch.groupValues[1].toDoubleOrNull()
                continue
            }
            val endMatch = SILENCE_END_REGEX.find(line)
            if (endMatch != null && currentStart != null) {
                val endVal = endMatch.groupValues[1].toDoubleOrNull()
                if (endVal != null && endVal > currentStart) {
                    ranges.add(AudioTimeRange(currentStart, endVal))
                }
                currentStart = null
            }
        }
        if (currentStart != null && totalDur > currentStart + 0.05) {
            ranges.add(AudioTimeRange(currentStart, totalDur))
        }
        return Result.success(ranges)
    }

    fun computeUnlockedSilenceCuts(
        detectedSilences: List<AudioTimeRange>,
        lockRegions: List<AudioTimeRange>,
        keepGapSec: Double = 0.15
    ): List<AudioTimeRange> {
        val halfGap = max(0.0, keepGapSec / 2.0)
        val out = mutableListOf<AudioTimeRange>()

        for (silence in detectedSilences) {
            val trimmedStart = silence.startSec + halfGap
            val trimmedEnd = silence.endSec - halfGap
            if (trimmedEnd - trimmedStart < 0.06) continue

            var fragments = listOf(AudioTimeRange(trimmedStart, trimmedEnd))
            for (lock in lockRegions) {
                val next = mutableListOf<AudioTimeRange>()
                for (frag in fragments) {
                    if (lock.endSec <= frag.startSec || lock.startSec >= frag.endSec) {
                        next.add(frag)
                    } else {
                        if (lock.startSec > frag.startSec + 0.04) {
                            next.add(AudioTimeRange(frag.startSec, lock.startSec))
                        }
                        if (lock.endSec < frag.endSec - 0.04) {
                            next.add(AudioTimeRange(lock.endSec, frag.endSec))
                        }
                    }
                }
                fragments = next
            }
            out.addAll(fragments.filter { it.durationSec >= 0.06 })
        }
        return mergeOverlappingRanges(out)
    }

    // === 2B. SILENCE-AWARE SMART SPLIT FOR GEMINI AUTO-CHUNKING ===
    fun computeSmartSplitPoints(
        totalDurationSec: Double,
        detectedSilences: List<AudioTimeRange>,
        targetChunkSec: Double = 120.0,
        searchWindowSec: Double = 22.0
    ): List<AudioTimeRange> {
        if (totalDurationSec <= 0.0) return emptyList()
        if (totalDurationSec <= targetChunkSec + 25.0) {
            return listOf(AudioTimeRange(0.0, totalDurationSec))
        }

        val out = mutableListOf<AudioTimeRange>()
        var cursor = 0.0
        while (totalDurationSec - cursor > targetChunkSec + 25.0) {
            val ideal = cursor + targetChunkSec
            val minSplit = max(cursor + 30.0, ideal - searchWindowSec)
            val maxSplit = min(totalDurationSec - 20.0, ideal + searchWindowSec)

            val bestSilence = detectedSilences
                .map { range -> (range.startSec + range.endSec) / 2.0 to range.durationSec }
                .filter { (mid, _) -> mid in minSplit..maxSplit }
                .minByOrNull { (mid, dur) -> abs(mid - ideal) - min(6.0, dur * 4.0) }

            val splitAt = bestSilence?.first ?: ideal
            out.add(AudioTimeRange(cursor, splitAt))
            cursor = splitAt
        }
        if (totalDurationSec > cursor + 0.1) {
            out.add(AudioTimeRange(cursor, totalDurationSec))
        }
        return out
    }

    suspend fun extractChunkMp3(
        sourceAudio: File,
        startSec: Double,
        endSec: Double,
        outputMp3: File,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputMp3.parentFile?.mkdirs()
        val safeStart = max(0.0, startSec)
        val dur = max(0.1, endSec - safeStart)
        val fastSeek = max(0.0, safeStart - 2.0)
        val innerOffset = max(0.0, safeStart - fastSeek)
        val cmd = "-y -ss ${fmtSec(fastSeek)} -i ${q(sourceAudio.absolutePath)} -ss ${fmtSec(innerOffset)} -t ${fmtSec(dur)} -vn -ac 1 -ar 16000 -c:a libmp3lame -b:a 32k ${q(outputMp3.absolutePath)}"
        return execute(cmd, outputMp3.absolutePath, dur, onProgress)
    }

    // === 2C. MEAN VOLUME MEASUREMENT (FFmpeg volumedetect) ===
    suspend fun measureMeanVolumeDb(
        audioFile: File,
        startSec: Double = 0.0,
        endSec: Double = -1.0
    ): Double? {
        if (!audioFile.exists()) return null
        val filter = if (endSec > startSec + 0.05) {
            "atrim=start=${fmtSec(max(0.0, startSec))}:end=${fmtSec(endSec)},asetpts=PTS-STARTPTS,volumedetect"
        } else {
            "volumedetect"
        }
        val expectedDur = if (endSec > startSec + 0.05) endSec - startSec else 0.0
        val cmd = "-i ${q(audioFile.absolutePath)} -af \"$filter\" -f null -"
        val res = execute(cmd, "", expectedDur)
        return MEAN_VOLUME_REGEX.find(res.logs)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    // === 2D. IN-PLACE PUNCH-IN SPLICE & INSERT (SHARED BY STAGE 1 & UTILITIES) ===
    suspend fun spliceReplaceSegment(
        sourceAudio: File,
        replaceStartSec: Double,
        replaceEndSec: Double,
        replacementClip: File,
        outputFile: File,
        tempWorkDir: File,
        crossfadeSec: Double = 0.018,
        matchLevel: Boolean = false,
        lightDenoise: Boolean = false,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        if (!sourceAudio.exists()) {
            return FfmpegRunResult(false, false, outputFile.absolutePath, "Source audio missing.", 0L)
        }
        if (!replacementClip.exists()) {
            return FfmpegRunResult(false, false, outputFile.absolutePath, "Replacement clip missing.", 0L)
        }

        val totalDur = probeDurationSec(sourceAudio.absolutePath)
        val repDur = probeDurationSec(replacementClip.absolutePath)
        if (totalDur <= 0.0 || repDur <= 0.02) {
            return FfmpegRunResult(false, false, outputFile.absolutePath, "Invalid audio durations.", 0L)
        }

        val s = replaceStartSec.coerceIn(0.0, totalDur)
        val e = replaceEndSec.coerceIn(s, totalDur)
        val hasBefore = s > 0.04
        val hasAfter = (totalDur - e) > 0.04

        outputFile.parentFile?.mkdirs()
        val batchDir = File(tempWorkDir, "splice_${System.currentTimeMillis()}").apply { mkdirs() }
        val prepRepFile = File(batchDir, "prep_rep.wav")

        try {
            val repFilters = mutableListOf<String>()
            if (lightDenoise) {
                repFilters.add("highpass=f=80")
                repFilters.add("afftdn=nf=-25")
            }
            if (matchLevel) {
                val (refStart, refEnd) = when {
                    s >= 1.0 -> max(0.0, s - 3.0) to s
                    (totalDur - e) >= 1.0 -> e to min(totalDur, e + 3.0)
                    else -> 0.0 to totalDur
                }
                val refDb = measureMeanVolumeDb(sourceAudio, refStart, refEnd)
                val repDb = measureMeanVolumeDb(replacementClip)
                if (refDb != null && repDb != null && refDb > -55.0 && repDb > -55.0) {
                    val gainDb = (refDb - repDb).coerceIn(-16.0, 16.0)
                    if (abs(gainDb) >= 0.4) {
                        repFilters.add("volume=${fmtSec(gainDb)}dB")
                        if (gainDb > 0.0) {
                            repFilters.add("alimiter=limit=0.95")
                        }
                    }
                }
            }
            repFilters.add("aformat=sample_rates=48000:channel_layouts=stereo")
            val prepCmd = "-y -i ${q(replacementClip.absolutePath)} -vn -af \"${repFilters.joinToString(",")}\" -ar 48000 -ac 2 -c:a pcm_s16le ${q(prepRepFile.absolutePath)}"
            val prepRes = execute(
                command = prepCmd,
                expectedOutputPath = prepRepFile.absolutePath,
                totalDurationSec = repDur,
                onProgress = { p -> onProgress?.invoke(p * 0.30f) }
            )
            if (!prepRes.success || !prepRepFile.exists()) return prepRes

            val codecArgs = codecArgsForFile(outputFile)
            val estOutDur = max(0.1, s + repDur + max(0.0, totalDur - e))

            if (!hasBefore && !hasAfter) {
                val cmd = "-y -i ${q(prepRepFile.absolutePath)} -vn $codecArgs ${q(outputFile.absolutePath)}"
                return execute(
                    command = cmd,
                    expectedOutputPath = outputFile.absolutePath,
                    totalDurationSec = estOutDur,
                    onProgress = { p -> onProgress?.invoke(0.30f + p * 0.70f) }
                )
            }

            if (hasBefore && !hasAfter) {
                val cf1 = max(0.002, min(crossfadeSec, min(s, repDur) * 0.4))
                val filter = "[0:a]atrim=start=0:end=${fmtSec(s)},asetpts=PTS-STARTPTS,aformat=sample_rates=48000:channel_layouts=stereo[b];" +
                    "[1:a]aformat=sample_rates=48000:channel_layouts=stereo[r];" +
                    "[b][r]acrossfade=d=${fmtSec(cf1)}:c1=tri:c2=tri[aout]"
                val cmd = "-y -i ${q(sourceAudio.absolutePath)} -i ${q(prepRepFile.absolutePath)} -vn -filter_complex ${q(filter)} -map \"[aout]\" $codecArgs ${q(outputFile.absolutePath)}"
                return execute(
                    command = cmd,
                    expectedOutputPath = outputFile.absolutePath,
                    totalDurationSec = estOutDur,
                    onProgress = { p -> onProgress?.invoke(0.30f + p * 0.70f) }
                )
            }

            if (!hasBefore && hasAfter) {
                val afterDur = max(0.04, totalDur - e)
                val cf2 = max(0.002, min(crossfadeSec, min(repDur, afterDur) * 0.4))
                val filter = "[1:a]aformat=sample_rates=48000:channel_layouts=stereo[r];" +
                    "[0:a]atrim=start=${fmtSec(e)}:end=${fmtSec(totalDur)},asetpts=PTS-STARTPTS,aformat=sample_rates=48000:channel_layouts=stereo[a];" +
                    "[r][a]acrossfade=d=${fmtSec(cf2)}:c1=tri:c2=tri[aout]"
                val cmd = "-y -i ${q(sourceAudio.absolutePath)} -i ${q(prepRepFile.absolutePath)} -vn -filter_complex ${q(filter)} -map \"[aout]\" $codecArgs ${q(outputFile.absolutePath)}"
                return execute(
                    command = cmd,
                    expectedOutputPath = outputFile.absolutePath,
                    totalDurationSec = estOutDur,
                    onProgress = { p -> onProgress?.invoke(0.30f + p * 0.70f) }
                )
            }

            val afterDur = max(0.04, totalDur - e)
            val cf1 = max(0.002, min(crossfadeSec, min(s, repDur) * 0.4))
            val cf2 = max(0.002, min(crossfadeSec, min(repDur, afterDur) * 0.4))
            val filter = "[0:a]asplit=2[src1][src2];" +
                "[src1]atrim=start=0:end=${fmtSec(s)},asetpts=PTS-STARTPTS,aformat=sample_rates=48000:channel_layouts=stereo[b];" +
                "[src2]atrim=start=${fmtSec(e)}:end=${fmtSec(totalDur)},asetpts=PTS-STARTPTS,aformat=sample_rates=48000:channel_layouts=stereo[a];" +
                "[1:a]aformat=sample_rates=48000:channel_layouts=stereo[r];" +
                "[b][r]acrossfade=d=${fmtSec(cf1)}:c1=tri:c2=tri[br];" +
                "[br][a]acrossfade=d=${fmtSec(cf2)}:c1=tri:c2=tri[aout]"
            val cmd = "-y -i ${q(sourceAudio.absolutePath)} -i ${q(prepRepFile.absolutePath)} -vn -filter_complex ${q(filter)} -map \"[aout]\" $codecArgs ${q(outputFile.absolutePath)}"
            return execute(
                command = cmd,
                expectedOutputPath = outputFile.absolutePath,
                totalDurationSec = estOutDur,
                onProgress = { p -> onProgress?.invoke(0.30f + p * 0.70f) }
            )
        } finally {
            batchDir.deleteRecursively()
        }
    }

    suspend fun insertClipAt(
        sourceAudio: File,
        insertAtSec: Double,
        insertedClip: File,
        outputFile: File,
        tempWorkDir: File,
        crossfadeSec: Double = CROSSFADE_SEC,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        val totalDur = probeDurationSec(sourceAudio.absolutePath)
        val safePos = insertAtSec.coerceIn(0.0, totalDur)
        return spliceReplaceSegment(
            sourceAudio = sourceAudio,
            replaceStartSec = safePos,
            replaceEndSec = safePos,
            replacementClip = insertedClip,
            outputFile = outputFile,
            tempWorkDir = tempWorkDir,
            crossfadeSec = crossfadeSec,
            matchLevel = false,
            lightDenoise = false,
            onProgress = onProgress
        )
    }

    suspend fun buildPunchInPreviewClip(
        sourceAudio: File,
        replaceStartSec: Double,
        replaceEndSec: Double,
        replacementClip: File,
        previewOutFile: File,
        tempWorkDir: File,
        contextSec: Double = 2.0,
        crossfadeSec: Double = 0.018,
        matchLevel: Boolean = false,
        lightDenoise: Boolean = false
    ): FfmpegRunResult {
        val totalDur = probeDurationSec(sourceAudio.absolutePath)
        if (totalDur <= 0.0) {
            return FfmpegRunResult(false, false, previewOutFile.absolutePath, "Invalid source duration.", 0L)
        }
        val winStart = max(0.0, replaceStartSec - contextSec)
        val winEnd = min(totalDur, replaceEndSec + contextSec)
        val batchDir = File(tempWorkDir, "p_prev_${System.currentTimeMillis()}").apply { mkdirs() }
        val sliceFile = File(batchDir, "slice.wav")

        try {
            val sliceRes = quickTrim(sourceAudio, sliceFile, winStart, winEnd)
            if (!sliceRes.success || !sliceFile.exists()) return sliceRes

            return spliceReplaceSegment(
                sourceAudio = sliceFile,
                replaceStartSec = max(0.0, replaceStartSec - winStart),
                replaceEndSec = max(0.0, replaceEndSec - winStart),
                replacementClip = replacementClip,
                outputFile = previewOutFile,
                tempWorkDir = batchDir,
                crossfadeSec = crossfadeSec,
                matchLevel = matchLevel,
                lightDenoise = lightDenoise
            )
        } finally {
            batchDir.deleteRecursively()
        }
    }

    // === 3. RENDER NON-DESTRUCTIVE CUTS + SILENCE-EDGE TRIMS ===
    suspend fun renderAudioExcludingCuts(
        sourceAudio: File,
        cutRegions: List<AudioTimeRange>,
        outputFile: File,
        tempWorkDir: File,
        exportAsMp3: Boolean = false,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        if (!sourceAudio.exists()) {
            return FfmpegRunResult(false, false, outputFile.absolutePath, "Source audio missing.", 0L)
        }
        outputFile.parentFile?.mkdirs()
        val totalDur = probeDurationSec(sourceAudio.absolutePath)
        if (totalDur <= 0.0) {
            return FfmpegRunResult(false, false, outputFile.absolutePath, "Invalid audio duration.", 0L)
        }

        val mergedCuts = mergeOverlappingRanges(
            cutRegions.map {
                AudioTimeRange(it.startSec.coerceIn(0.0, totalDur), it.endSec.coerceIn(0.0, totalDur))
            }.filter { it.durationSec >= 0.02 }
        )

        val keptSegments = computeKeptSegments(totalDur, mergedCuts)
        if (keptSegments.isEmpty()) {
            return FfmpegRunResult(false, false, outputFile.absolutePath, "All audio is cut; nothing left to render.", 0L)
        }

        val codecArgs = if (exportAsMp3) {
            "-ar 48000 -ac 2 -c:a libmp3lame -b:a 192k"
        } else {
            codecArgsForFile(outputFile)
        }

        val keptDur = keptSegments.sumOf { it.durationSec }

        if (keptSegments.size == 1) {
            val seg = keptSegments[0]
            val s = fmtSec(seg.startSec)
            val e = fmtSec(seg.endSec)
            val cmd = "-y -i ${q(sourceAudio.absolutePath)} -vn -af \"atrim=start=$s:end=$e,asetpts=PTS-STARTPTS\" $codecArgs ${q(outputFile.absolutePath)}"
            return execute(cmd, outputFile.absolutePath, keptDur, onProgress)
        }

        if (keptSegments.size <= MAX_DIRECT_ACROSSFADE_INPUTS) {
            val filterParts = mutableListOf<String>()
            keptSegments.forEachIndexed { idx, seg ->
                val s = fmtSec(seg.startSec)
                val e = fmtSec(seg.endSec)
                filterParts.add("[0:a]atrim=start=$s:end=$e,asetpts=PTS-STARTPTS,aformat=sample_rates=48000:channel_layouts=stereo[s$idx]")
            }
            var prev = "[s0]"
            for (i in 1 until keptSegments.size) {
                val out = if (i == keptSegments.lastIndex) "[aout]" else "[x$i]"
                val cf = min(CROSSFADE_SEC, min(keptSegments[i - 1].durationSec, keptSegments[i].durationSec) * 0.4)
                val cfStr = fmtSec(max(0.002, cf))
                filterParts.add("$prev[s$i]acrossfade=d=$cfStr:c1=tri:c2=tri$out")
                prev = out
            }
            val cmd = "-y -i ${q(sourceAudio.absolutePath)} -vn -filter_complex ${q(filterParts.joinToString(";"))} -map \"[aout]\" $codecArgs ${q(outputFile.absolutePath)}"
            return execute(cmd, outputFile.absolutePath, keptDur, onProgress)
        }

        val batchDir = File(tempWorkDir, "cut_render_${System.currentTimeMillis()}").apply { mkdirs() }
        val segFiles = mutableListOf<File>()
        try {
            keptSegments.forEachIndexed { idx, seg ->
                val segOut = File(batchDir, "seg_${idx.toString().padStart(4, '0')}.wav")
                val dur = seg.durationSec
                val fade = min(LARGE_CONCAT_FADE_SEC, dur * 0.25)
                val fadeOutStart = max(0.0, dur - fade)
                val s = fmtSec(seg.startSec)
                val e = fmtSec(seg.endSec)
                val fStr = fmtSec(fade)
                val foStr = fmtSec(fadeOutStart)
                val cmd = "-y -i ${q(sourceAudio.absolutePath)} -vn -af \"atrim=start=$s:end=$e,asetpts=PTS-STARTPTS,afade=t=in:st=0:d=$fStr,afade=t=out:st=$foStr:d=$fStr\" -ar 48000 -ac 2 -c:a pcm_s16le ${q(segOut.absolutePath)}"
                val r = execute(cmd, segOut.absolutePath, dur)
                if (!r.success) return r
                segFiles.add(segOut)
                onProgress?.invoke(((idx + 1).toFloat() / (keptSegments.size + 1)) * 0.85f)
            }

            val listFile = File(batchDir, "concat_list.txt")
            listFile.writeText(segFiles.joinToString("\n") { "file '${it.absolutePath.replace("'", "'\\''")}'" })
            val concatCmd = "-y -f concat -safe 0 -i ${q(listFile.absolutePath)} -vn $codecArgs ${q(outputFile.absolutePath)}"
            return execute(concatCmd, outputFile.absolutePath, keptDur, onProgress)
        } finally {
            batchDir.deleteRecursively()
        }
    }

    // === 4. GEMINI STT 32kbps MONO 16kHz MP3 COMPRESSION ===
    suspend fun compressForGeminiStt(
        sourceAudio: File,
        outputMp3: File,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputMp3.parentFile?.mkdirs()
        val dur = probeDurationSec(sourceAudio.absolutePath)
        val cmd = "-y -i ${q(sourceAudio.absolutePath)} -vn -ac 1 -ar 16000 -c:a libmp3lame -b:a 32k ${q(outputMp3.absolutePath)}"
        return execute(cmd, outputMp3.absolutePath, dur, onProgress)
    }

    // === 5. FINAL MASTER MP3 EXPORT (192kbps 48kHz STEREO) ===
    suspend fun exportFinalMasterMp3(
        sourceAudio: File,
        outputMp3: File,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputMp3.parentFile?.mkdirs()
        val dur = probeDurationSec(sourceAudio.absolutePath)
        val cmd = "-y -i ${q(sourceAudio.absolutePath)} -vn -ar 48000 -ac 2 -c:a libmp3lame -b:a 192k ${q(outputMp3.absolutePath)}"
        return execute(cmd, outputMp3.absolutePath, dur, onProgress)
    }

    // === 6. P0 UTILITY TOOLS ===
    suspend fun quickTrim(
        inputFile: File,
        outputFile: File,
        startSec: Double,
        endSec: Double,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputFile.parentFile?.mkdirs()
        val safeStart = max(0.0, startSec)
        val safeEnd = max(safeStart + 0.05, endSec)
        val dur = safeEnd - safeStart
        val codec = codecArgsForFile(outputFile)
        val cmd = "-y -i ${q(inputFile.absolutePath)} -vn -af \"atrim=start=${fmtSec(safeStart)}:end=${fmtSec(safeEnd)},asetpts=PTS-STARTPTS\" $codec ${q(outputFile.absolutePath)}"
        return execute(cmd, outputFile.absolutePath, dur, onProgress)
    }

    suspend fun convertFormat(
        inputFile: File,
        outputFile: File,
        targetFormat: String,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputFile.parentFile?.mkdirs()
        val dur = probeDurationSec(inputFile.absolutePath)
        val codecArgs = when (targetFormat.lowercase()) {
            "mp3" -> "-ar 48000 -ac 2 -c:a libmp3lame -b:a 192k"
            "m4a", "aac" -> "-ar 48000 -ac 2 -c:a aac -b:a 192k"
            else -> "-ar 48000 -ac 2 -c:a pcm_s16le"
        }
        val cmd = "-y -i ${q(inputFile.absolutePath)} -vn $codecArgs ${q(outputFile.absolutePath)}"
        return execute(cmd, outputFile.absolutePath, dur, onProgress)
    }

    suspend fun normalizeLoudness(
        inputFile: File,
        outputFile: File,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputFile.parentFile?.mkdirs()
        val dur = probeDurationSec(inputFile.absolutePath)
        val codecArgs = codecArgsForFile(outputFile)
        val cmd = "-y -i ${q(inputFile.absolutePath)} -vn -af \"highpass=f=80,afftdn=nf=-25,loudnorm=I=-16:TP=-1.5:LRA=11\" $codecArgs ${q(outputFile.absolutePath)}"
        return execute(cmd, outputFile.absolutePath, dur, onProgress)
    }

    suspend fun extractAudioFromVideo(
        videoFile: File,
        outputWavFile: File,
        onProgress: ((Float) -> Unit)? = null
    ): FfmpegRunResult {
        outputWavFile.parentFile?.mkdirs()
        val dur = probeDurationSec(videoFile.absolutePath)
        val cmd = "-y -i ${q(videoFile.absolutePath)} -vn -ar 48000 -ac 2 -c:a pcm_s16le ${q(outputWavFile.absolutePath)}"
        return execute(cmd, outputWavFile.absolutePath, dur, onProgress)
    }

    private suspend fun concatLargeSegmentList(
        inputs: List<File>,
        outputWavFile: File,
        tempWorkDir: File,
        onProgress: ((Float) -> Unit)?
    ): FfmpegRunResult {
        val batchDir = File(tempWorkDir, "stitch_large_${System.currentTimeMillis()}").apply { mkdirs() }
        val fadedFiles = mutableListOf<File>()
        try {
            var totalDur = 0.0
            inputs.forEachIndexed { idx, file ->
                val dur = probeDurationSec(file.absolutePath)
                totalDur += dur
                val outSeg = File(batchDir, "take_${idx.toString().padStart(4, '0')}.wav")
                val fade = min(LARGE_CONCAT_FADE_SEC, max(0.002, dur * 0.25))
                val fadeOutSt = max(0.0, dur - fade)
                val cmd = "-y -i ${q(file.absolutePath)} -vn -af \"afade=t=in:st=0:d=${fmtSec(fade)},afade=t=out:st=${fmtSec(fadeOutSt)}:d=${fmtSec(fade)}\" -ar 48000 -ac 2 -c:a pcm_s16le ${q(outSeg.absolutePath)}"
                val res = execute(cmd, outSeg.absolutePath, dur)
                if (!res.success) return res
                fadedFiles.add(outSeg)
                onProgress?.invoke(((idx + 1).toFloat() / (inputs.size + 1)) * 0.85f)
            }

            val listFile = File(batchDir, "takes_list.txt")
            listFile.writeText(fadedFiles.joinToString("\n") { "file '${it.absolutePath.replace("'", "'\\''")}'" })
            val concatCmd = "-y -f concat -safe 0 -i ${q(listFile.absolutePath)} -vn -ar 48000 -ac 2 -c:a pcm_s16le ${q(outputWavFile.absolutePath)}"
            return execute(concatCmd, outputWavFile.absolutePath, totalDur, onProgress)
        } finally {
            batchDir.deleteRecursively()
        }
    }

    fun mergeOverlappingRanges(ranges: List<AudioTimeRange>): List<AudioTimeRange> {
        if (ranges.size <= 1) return ranges
        val sorted = ranges.sortedBy { it.startSec }
        val merged = mutableListOf(sorted.first())
        for (i in 1 until sorted.size) {
            val prev = merged.last()
            val cur = sorted[i]
            if (cur.startSec <= prev.endSec + 0.01) {
                merged[merged.lastIndex] = AudioTimeRange(prev.startSec, max(prev.endSec, cur.endSec))
            } else {
                merged.add(cur)
            }
        }
        return merged
    }

    fun computeKeptSegments(totalDurationSec: Double, mergedCuts: List<AudioTimeRange>): List<AudioTimeRange> {
        val kept = mutableListOf<AudioTimeRange>()
        var cursor = 0.0
        for (cut in mergedCuts) {
            if (cut.startSec > cursor + 0.02) {
                kept.add(AudioTimeRange(cursor, cut.startSec))
            }
            cursor = max(cursor, cut.endSec)
        }
        if (totalDurationSec > cursor + 0.02) {
            kept.add(AudioTimeRange(cursor, totalDurationSec))
        }
        return kept
    }

    private fun codecArgsForFile(file: File): String = when (file.extension.lowercase(Locale.US)) {
        "mp3" -> "-ar 48000 -ac 2 -c:a libmp3lame -b:a 192k"
        "m4a", "aac" -> "-ar 48000 -ac 2 -c:a aac -b:a 192k"
        else -> "-ar 48000 -ac 2 -c:a pcm_s16le"
    }

    private fun fmtSec(sec: Double): String = String.format(Locale.US, "%.3f", sec)

    private fun q(path: String): String = "\"${path.replace("\"", "\\\"")}\""
}
