package com.tkr.voicestudio.core.engine.waveform

import com.tkr.voicestudio.core.engine.audio.FfmpegAudioEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 3-Level LOD peak representation:
 * - coarse: 20 peaks/sec (zoomed-out overview)
 * - medium: 60 peaks/sec (standard editing)
 * - fine:   160 peaks/sec (zoomed-in precision cut)
 */
data class WaveformPeakData(
    val durationSec: Double,
    val coarseRate: Int,
    val coarsePeaks: FloatArray,
    val mediumRate: Int,
    val mediumPeaks: FloatArray,
    val fineRate: Int,
    val finePeaks: FloatArray
) {
    fun selectLevel(dpPerSecond: Float): Pair<Int, FloatArray> {
        return when {
            dpPerSecond < 38f -> coarseRate to coarsePeaks
            dpPerSecond < 110f -> mediumRate to mediumPeaks
            else -> fineRate to finePeaks
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformPeakData) return false
        return durationSec == other.durationSec &&
            coarseRate == other.coarseRate &&
            mediumRate == other.mediumRate &&
            fineRate == other.fineRate &&
            finePeaks.size == other.finePeaks.size
    }

    override fun hashCode(): Int {
        var result = durationSec.hashCode()
        result = 31 * result + finePeaks.size
        return result
    }
}

/**
 * Zero-dependency LOD Peak Cache generator & reader.
 * Fast-paths standard PCM WAV directly in Kotlin; falls back to FFmpeg 8kHz s16le decode for MP3/M4A/etc.
 */
class WaveformPeakEngine(
    private val ffmpegEngine: FfmpegAudioEngine
) {
    companion object {
        private const val CACHE_MAGIC = 0x544B5250 // "TKRP"
        private const val CACHE_VERSION = 1
        const val COARSE_RATE = 20
        const val MEDIUM_RATE = 60
        const val FINE_RATE = 160
        private const val FALLBACK_DECODE_SR = 8000
    }

    suspend fun loadOrGeneratePeaks(
        audioFile: File,
        cacheFile: File,
        tempDir: File
    ): Result<WaveformPeakData> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Audio file not found."))
        }

        // 1. Try instant cache hit
        if (cacheFile.exists()) {
            readCacheIfValid(cacheFile, audioFile)?.let { cached ->
                return@withContext Result.success(cached)
            }
        }

        // 2. Fast-path standard PCM WAV directly
        val wavAttempt = if (audioFile.extension.equals("wav", ignoreCase = true)) {
            runCatching { computePeaksDirectlyFromWav(audioFile) }.getOrNull()
        } else {
            null
        }

        val generated = wavAttempt ?: computePeaksViaFfmpeg(audioFile, tempDir)
            .getOrElse { return@withContext Result.failure(it) }

        // 3. Persist compact binary .peaks file
        runCatching { writeCache(cacheFile, audioFile, generated) }
        Result.success(generated)
    }

    private fun computePeaksDirectlyFromWav(wavFile: File): WaveformPeakData? {
        RandomAccessFile(wavFile, "r").use { raf ->
            if (raf.length() < 44L) return null
            val riff = ByteArray(12)
            raf.readFully(riff)
            if (String(riff, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                String(riff, 8, 4, Charsets.US_ASCII) != "WAVE"
            ) {
                return null
            }

            var audioFormat = 0
            var channels = 0
            var sampleRate = 0
            var bitsPerSample = 0
            var dataOffset = -1L
            var dataSize = 0L

            while (raf.filePointer + 8 <= raf.length()) {
                val chunkIdBytes = ByteArray(4)
                raf.readFully(chunkIdBytes)
                val chunkId = String(chunkIdBytes, Charsets.US_ASCII)
                val chunkSize = readIntLE(raf).toLong() and 0xFFFFFFFFL
                val nextChunkPos = raf.filePointer + chunkSize + (chunkSize and 1L)

                when (chunkId) {
                    "fmt " -> {
                        if (chunkSize < 16) return null
                        audioFormat = readShortLE(raf)
                        channels = readShortLE(raf)
                        sampleRate = readIntLE(raf)
                        raf.skipBytes(6) // byteRate + blockAlign
                        bitsPerSample = readShortLE(raf)
                    }
                    "data" -> {
                        dataOffset = raf.filePointer
                        dataSize = min(chunkSize, raf.length() - dataOffset)
                        break
                    }
                }
                if (nextChunkPos > raf.length() || nextChunkPos <= raf.filePointer) break
                raf.seek(nextChunkPos)
            }

            // Support PCM (format 1), 16-bit or 24-bit, mono or stereo
            if (audioFormat != 1 || dataOffset < 0 || sampleRate <= 0 || channels !in 1..2 ||
                (bitsPerSample != 16 && bitsPerSample != 24)
            ) {
                return null
            }

            val bytesPerSample = bitsPerSample / 8
            val frameSize = bytesPerSample * channels
            val totalFrames = dataSize / frameSize
            if (totalFrames <= 0L) return null

            val durationSec = totalFrames.toDouble() / sampleRate.toDouble()
            val fineCount = max(1, (durationSec * FINE_RATE).toInt() + 1)
            val finePeaks = FloatArray(fineCount)
            val framesPerFineBucket = max(1.0, sampleRate.toDouble() / FINE_RATE.toDouble())

            raf.seek(dataOffset)
            val buf = ByteArray(frameSize * 4096)
            var bytesRemaining = dataSize
            var frameIndex = 0L
            val maxSampleVal = if (bitsPerSample == 24) 8388608f else 32768f

            while (bytesRemaining > 0L) {
                val toRead = min(buf.size.toLong(), bytesRemaining).toInt()
                val read = raf.read(buf, 0, toRead)
                if (read <= 0) break
                val usableBytes = (read / frameSize) * frameSize
                var offset = 0

                while (offset + frameSize <= usableBytes) {
                    var framePeak = 0f
                    for (ch in 0 until channels) {
                        val pos = offset + ch * bytesPerSample
                        val sampleVal = if (bitsPerSample == 24) {
                            val b0 = buf[pos].toInt() and 0xFF
                            val b1 = buf[pos + 1].toInt() and 0xFF
                            val b2 = buf[pos + 2].toInt()
                            abs(((b2 shl 16) or (b1 shl 8) or b0) / maxSampleVal)
                        } else {
                            val lo = buf[pos].toInt() and 0xFF
                            val hi = buf[pos + 1].toInt()
                            abs(((hi shl 8) or lo) / maxSampleVal)
                        }
                        if (sampleVal > framePeak) framePeak = sampleVal
                    }

                    val bucket = (frameIndex / framesPerFineBucket).toInt().coerceIn(0, fineCount - 1)
                    if (framePeak > finePeaks[bucket]) {
                        finePeaks[bucket] = framePeak.coerceIn(0f, 1f)
                    }
                    frameIndex++
                    offset += frameSize
                }
                bytesRemaining -= read
            }

            return buildMultiResolution(durationSec, finePeaks)
        }
    }

    private suspend fun computePeaksViaFfmpeg(
        audioFile: File,
        tempDir: File
    ): Result<WaveformPeakData> {
        tempDir.mkdirs()
        val rawPcm = File(tempDir, "peaks_decode_${System.currentTimeMillis()}.pcm")
        try {
            val safePath = audioFile.absolutePath.replace("\"", "\\\"")
            val safeOut = rawPcm.absolutePath.replace("\"", "\\\"")
            val cmd = "-y -i \"$safePath\" -vn -ac 1 -ar $FALLBACK_DECODE_SR -f s16le \"$safeOut\""
            val res = ffmpegEngine.execute(cmd, rawPcm.absolutePath)
            if (!res.success || !rawPcm.exists() || rawPcm.length() < 2L) {
                return Result.failure(IllegalStateException("Failed to decode audio for waveform."))
            }

            val totalSamples = rawPcm.length() / 2L
            val durationSec = totalSamples.toDouble() / FALLBACK_DECODE_SR.toDouble()
            val fineCount = max(1, (durationSec * FINE_RATE).toInt() + 1)
            val finePeaks = FloatArray(fineCount)
            val samplesPerBucket = FALLBACK_DECODE_SR.toDouble() / FINE_RATE.toDouble()

            BufferedInputStream(FileInputStream(rawPcm), 64 * 1024).use { bis ->
                val buf = ByteArray(32 * 1024)
                var sampleIdx = 0L
                while (true) {
                    val read = bis.read(buf)
                    if (read <= 1) break
                    val usable = read and 0x7FFFFFFE
                    var i = 0
                    while (i < usable) {
                        val lo = buf[i].toInt() and 0xFF
                        val hi = buf[i + 1].toInt()
                        val amp = abs(((hi shl 8) or lo) / 32768f).coerceIn(0f, 1f)
                        val bucket = (sampleIdx / samplesPerBucket).toInt().coerceIn(0, fineCount - 1)
                        if (amp > finePeaks[bucket]) finePeaks[bucket] = amp
                        sampleIdx++
                        i += 2
                    }
                }
            }

            return Result.success(buildMultiResolution(durationSec, finePeaks))
        } finally {
            rawPcm.delete()
        }
    }

    private fun buildMultiResolution(durationSec: Double, finePeaks: FloatArray): WaveformPeakData {
        val mediumPeaks = downsamplePeaks(finePeaks, FINE_RATE, MEDIUM_RATE, durationSec)
        val coarsePeaks = downsamplePeaks(finePeaks, FINE_RATE, COARSE_RATE, durationSec)
        return WaveformPeakData(
            durationSec = durationSec,
            coarseRate = COARSE_RATE,
            coarsePeaks = coarsePeaks,
            mediumRate = MEDIUM_RATE,
            mediumPeaks = mediumPeaks,
            fineRate = FINE_RATE,
            finePeaks = finePeaks
        )
    }

    private fun downsamplePeaks(
        fine: FloatArray,
        fineRate: Int,
        targetRate: Int,
        durationSec: Double
    ): FloatArray {
        val targetCount = max(1, (durationSec * targetRate).toInt() + 1)
        val out = FloatArray(targetCount)
        val ratio = fineRate.toDouble() / targetRate.toDouble()
        for (i in 0 until targetCount) {
            val start = (i * ratio).toInt().coerceIn(0, fine.lastIndex)
            val end = ((i + 1) * ratio).toInt().coerceIn(start + 1, fine.size)
            var peak = 0f
            for (j in start until end) {
                if (fine[j] > peak) peak = fine[j]
            }
            out[i] = peak
        }
        return out
    }

    private fun writeCache(cacheFile: File, sourceFile: File, data: WaveformPeakData) {
        cacheFile.parentFile?.mkdirs()
        DataOutputStream(BufferedOutputStream(FileOutputStream(cacheFile))).use { dos ->
            dos.writeInt(CACHE_MAGIC)
            dos.writeInt(CACHE_VERSION)
            dos.writeLong(sourceFile.length())
            dos.writeLong(sourceFile.lastModified())
            dos.writeDouble(data.durationSec)
            writePeakArray(dos, data.coarseRate, data.coarsePeaks)
            writePeakArray(dos, data.mediumRate, data.mediumPeaks)
            writePeakArray(dos, data.fineRate, data.finePeaks)
        }
    }

    private fun readCacheIfValid(cacheFile: File, sourceFile: File): WaveformPeakData? {
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(cacheFile))).use { dis ->
                if (dis.readInt() != CACHE_MAGIC) return null
                if (dis.readInt() != CACHE_VERSION) return null
                val cachedSize = dis.readLong()
                val cachedMod = dis.readLong()
                if (cachedSize != sourceFile.length() || cachedMod != sourceFile.lastModified()) {
                    return null
                }
                val duration = dis.readDouble()
                val (cRate, cPeaks) = readPeakArray(dis)
                val (mRate, mPeaks) = readPeakArray(dis)
                val (fRate, fPeaks) = readPeakArray(dis)
                WaveformPeakData(
                    durationSec = duration,
                    coarseRate = cRate,
                    coarsePeaks = cPeaks,
                    mediumRate = mRate,
                    mediumPeaks = mPeaks,
                    fineRate = fRate,
                    finePeaks = fPeaks
                )
            }
        }.getOrNull()
    }

    private fun writePeakArray(dos: DataOutputStream, rate: Int, peaks: FloatArray) {
        dos.writeInt(rate)
        dos.writeInt(peaks.size)
        val bytes = ByteArray(peaks.size)
        for (i in peaks.indices) {
            bytes[i] = (peaks[i].coerceIn(0f, 1f) * 255f).toInt().toByte()
        }
        dos.write(bytes)
    }

    private fun readPeakArray(dis: DataInputStream): Pair<Int, FloatArray> {
        val rate = dis.readInt()
        val count = dis.readInt()
        val bytes = ByteArray(count)
        dis.readFully(bytes)
        val floats = FloatArray(count) { idx ->
            (bytes[idx].toInt() and 0xFF) / 255f
        }
        return rate to floats
    }

    private fun readShortLE(raf: RandomAccessFile): Int {
        val b0 = raf.readUnsignedByte()
        val b1 = raf.readUnsignedByte()
        return (b1 shl 8) or b0
    }

    private fun readIntLE(raf: RandomAccessFile): Int {
        val b0 = raf.readUnsignedByte()
        val b1 = raf.readUnsignedByte()
        val b2 = raf.readUnsignedByte()
        val b3 = raf.readUnsignedByte()
        return (b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0
    }
}
