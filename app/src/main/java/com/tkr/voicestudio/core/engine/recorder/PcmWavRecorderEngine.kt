package com.tkr.voicestudio.core.engine.recorder

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

data class RecorderMeterState(
    val isRecording: Boolean = false,
    val elapsedSec: Double = 0.0,
    val rmsNormalized: Float = 0f,
    val peakNormalized: Float = 0f,
    val dbfs: Float = -60f,
    val isClipping: Boolean = false,
    val actualSourceName: String = "MIC",
    val actualBitDepth: Int = 16,
    val sampleRate: Int = 48000,
    val recentBars: List<Float> = List(36) { 0f }
)

data class RecordedTakeResult(
    val file: File,
    val durationSec: Double,
    val sampleRate: Int,
    val bitDepth: Int,
    val audioSourceUsed: String
)

/**
 * Zero-dependency studio WAV recorder engine.
 * - Supports MIC (full hardware preamp loudness) or UNPROCESSED (raw, minimal DSP).
 * - Optional clean Digital Input Gain (0dB to +24dB) with smooth tanh soft-limiter
 *   to boost quiet mics/UNPROCESSED capture without harsh digital clipping.
 */
class PcmWavRecorderEngine {

    companion object {
        const val SAMPLE_RATE_HZ = 48000
        const val CHANNELS = 1
        private const val METER_INTERVAL_MS = 40L // ~25fps
        private const val BAR_HISTORY_COUNT = 36
        private const val CLIPPING_THRESHOLD = 0.985f
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _meterState = MutableStateFlow(RecorderMeterState())
    val meterState: StateFlow<RecorderMeterState> = _meterState.asStateFlow()

    @Volatile
    private var recordingFlag = false

    private var recordJob: Job? = null
    private var activeFile: File? = null
    private var activeBitDepth: Int = 16
    private var activeSourceLabel: String = "MIC"
    private var totalPcmBytesWritten: Long = 0L

    @SuppressLint("MissingPermission")
    suspend fun startRecording(
        outputFile: File,
        preferUnprocessed: Boolean = false,
        requestedBitDepth: Int = 16,
        gainDb: Float = 0f
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (recordingFlag) {
            return@withContext Result.failure(IllegalStateException("Recorder is already active."))
        }

        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val initResult = createBestAudioRecord(preferUnprocessed, requestedBitDepth)
            ?: return@withContext Result.failure(
                IllegalStateException("Failed to initialize AudioRecord. Check RECORD_AUDIO permission.")
            )

        val (audioRecord, bitDepth, sourceLabel, bufferSizeBytes) = initResult
        val clampedGainDb = gainDb.coerceIn(0f, 24f)
        val linearGain = if (clampedGainDb > 0.05f) {
            10.0.pow(clampedGainDb.toDouble() / 20.0)
        } else {
            1.0
        }

        activeFile = outputFile
        activeBitDepth = bitDepth
        activeSourceLabel = sourceLabel
        totalPcmBytesWritten = 0L
        recordingFlag = true

        val initialBars = ArrayDeque<Float>(BAR_HISTORY_COUNT).apply {
            repeat(BAR_HISTORY_COUNT) { addLast(0f) }
        }

        _meterState.value = RecorderMeterState(
            isRecording = true,
            elapsedSec = 0.0,
            actualSourceName = sourceLabel,
            actualBitDepth = bitDepth,
            sampleRate = SAMPLE_RATE_HZ,
            recentBars = initialBars.toList()
        )

        recordJob = engineScope.launch {
            val readBuffer = ByteArray(bufferSizeBytes)
            val bytesPerSample = bitDepth / 8
            val bytesPerSecond = SAMPLE_RATE_HZ * CHANNELS * bytesPerSample
            var lastMeterEmitMs = 0L

            try {
                FileOutputStream(outputFile).use { fos ->
                    BufferedOutputStream(fos, 32 * 1024).use { bos ->
                        bos.write(buildWavHeader(0L, SAMPLE_RATE_HZ, CHANNELS, bitDepth))

                        audioRecord.startRecording()

                        while (recordingFlag && isActive) {
                            val bytesRead = audioRecord.read(readBuffer, 0, readBuffer.size)
                            if (bytesRead > 0) {
                                if (linearGain > 1.001) {
                                    applyGainWithSoftLimiter(readBuffer, bytesRead, bitDepth, linearGain)
                                }

                                bos.write(readBuffer, 0, bytesRead)
                                totalPcmBytesWritten += bytesRead

                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastMeterEmitMs >= METER_INTERVAL_MS) {
                                    lastMeterEmitMs = nowMs
                                    val stats = analyzePcmLevels(readBuffer, bytesRead, bitDepth)
                                    val elapsed = totalPcmBytesWritten.toDouble() / bytesPerSecond.toDouble()

                                    if (initialBars.size >= BAR_HISTORY_COUNT) {
                                        initialBars.removeFirst()
                                    }
                                    initialBars.addLast(stats.rmsNormalized)

                                    _meterState.value = RecorderMeterState(
                                        isRecording = true,
                                        elapsedSec = elapsed,
                                        rmsNormalized = stats.rmsNormalized,
                                        peakNormalized = stats.peakNormalized,
                                        dbfs = stats.dbfs,
                                        isClipping = stats.peakNormalized >= CLIPPING_THRESHOLD,
                                        actualSourceName = sourceLabel,
                                        actualBitDepth = bitDepth,
                                        sampleRate = SAMPLE_RATE_HZ,
                                        recentBars = initialBars.toList()
                                    )
                                }
                            }
                        }

                        bos.flush()
                    }
                }
            } finally {
                runCatching {
                    if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        audioRecord.stop()
                    }
                }
                runCatching { audioRecord.release() }
                patchWavHeader(outputFile, totalPcmBytesWritten, SAMPLE_RATE_HZ, CHANNELS, bitDepth)
            }
        }

        Result.success(Unit)
    }

    suspend fun stopRecording(): Result<RecordedTakeResult> = withContext(Dispatchers.IO) {
        if (!recordingFlag && recordJob == null) {
            return@withContext Result.failure(IllegalStateException("Recorder is not active."))
        }

        recordingFlag = false
        recordJob?.join()
        recordJob = null

        val outFile = activeFile
        val bytesPerSecond = SAMPLE_RATE_HZ * CHANNELS * (activeBitDepth / 8)
        val durationSec = if (bytesPerSecond > 0) {
            totalPcmBytesWritten.toDouble() / bytesPerSecond.toDouble()
        } else {
            0.0
        }

        resetMeterIdle()

        if (outFile == null || !outFile.exists() || totalPcmBytesWritten <= 0L) {
            outFile?.delete()
            return@withContext Result.failure(IllegalStateException("No audio data captured."))
        }

        Result.success(
            RecordedTakeResult(
                file = outFile,
                durationSec = durationSec,
                sampleRate = SAMPLE_RATE_HZ,
                bitDepth = activeBitDepth,
                audioSourceUsed = activeSourceLabel
            )
        )
    }

    suspend fun discardCurrentRecording() = withContext(Dispatchers.IO) {
        recordingFlag = false
        recordJob?.join()
        recordJob = null
        activeFile?.delete()
        activeFile = null
        totalPcmBytesWritten = 0L
        resetMeterIdle()
    }

    fun release() {
        recordingFlag = false
        recordJob?.cancel()
        recordJob = null
        resetMeterIdle()
    }

    private fun resetMeterIdle() {
        _meterState.value = RecorderMeterState(
            isRecording = false,
            elapsedSec = 0.0,
            actualSourceName = activeSourceLabel,
            actualBitDepth = activeBitDepth,
            sampleRate = SAMPLE_RATE_HZ
        )
    }

    private fun applyGainWithSoftLimiter(
        buffer: ByteArray,
        length: Int,
        bitDepth: Int,
        linearGain: Double
    ) {
        if (bitDepth == 24) {
            var i = 0
            val maxVal = 8388607.0
            while (i + 2 < length) {
                val b0 = buffer[i].toInt() and 0xFF
                val b1 = buffer[i + 1].toInt() and 0xFF
                val b2 = buffer[i + 2].toInt()
                val raw = (b2 shl 16) or (b1 shl 8) or b0
                val boosted = (raw / maxVal) * linearGain
                val limited = softLimit(boosted)
                val outInt = (limited * maxVal).toInt().coerceIn(-8388608, 8388607)
                buffer[i] = (outInt and 0xFF).toByte()
                buffer[i + 1] = ((outInt shr 8) and 0xFF).toByte()
                buffer[i + 2] = ((outInt shr 16) and 0xFF).toByte()
                i += 3
            }
        } else {
            var i = 0
            val maxVal = 32767.0
            while (i + 1 < length) {
                val lo = buffer[i].toInt() and 0xFF
                val hi = buffer[i + 1].toInt()
                val raw = (hi shl 8) or lo
                val boosted = (raw / maxVal) * linearGain
                val limited = softLimit(boosted)
                val outInt = (limited * maxVal).toInt().coerceIn(-32768, 32767)
                buffer[i] = (outInt and 0xFF).toByte()
                buffer[i + 1] = ((outInt shr 8) and 0xFF).toByte()
                i += 2
            }
        }
    }

    private fun softLimit(x: Double): Double {
        val ax = abs(x)
        if (ax <= 0.85) return x
        val sign = if (x >= 0.0) 1.0 else -1.0
        val knee = 0.85 + 0.14 * tanh((ax - 0.85) / 0.14)
        return sign * knee.coerceAtMost(0.995)
    }

    private data class AudioRecordSetup(
        val record: AudioRecord,
        val bitDepth: Int,
        val sourceLabel: String,
        val bufferSizeBytes: Int
    )

    @SuppressLint("MissingPermission")
    private fun createBestAudioRecord(
        preferUnprocessed: Boolean,
        requestedBitDepth: Int
    ): AudioRecordSetup? {
        val sources = buildList {
            if (preferUnprocessed) {
                add(MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED")
                add(MediaRecorder.AudioSource.MIC to "MIC")
            } else {
                add(MediaRecorder.AudioSource.MIC to "MIC")
                add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_REC")
            }
        }

        val encodings = buildList {
            if (requestedBitDepth == 24 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(AudioFormat.ENCODING_PCM_24BIT_PACKED to 24)
            }
            add(AudioFormat.ENCODING_PCM_16BIT to 16)
        }

        for ((encoding, bitDepth) in encodings) {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                encoding
            )
            if (minBuf <= 0) continue
            val frameAlign = (bitDepth / 8) * CHANNELS
            val rawSize = max(minBuf * 2, 4096)
            val bufferSize = (rawSize / frameAlign) * frameAlign

            for ((source, sourceLabel) in sources) {
                val candidate = runCatching {
                    AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(encoding)
                                .setSampleRate(SAMPLE_RATE_HZ)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(bufferSize)
                        .build()
                }.getOrNull()

                if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return AudioRecordSetup(candidate, bitDepth, sourceLabel, bufferSize)
                } else {
                    runCatching { candidate?.release() }
                }
            }
        }
        return null
    }

    private data class PcmLevelStats(
        val rmsNormalized: Float,
        val peakNormalized: Float,
        val dbfs: Float
    )

    private fun analyzePcmLevels(buffer: ByteArray, length: Int, bitDepth: Int): PcmLevelStats {
        var sumSq = 0.0
        var peak = 0.0
        var sampleCount = 0

        if (bitDepth == 24) {
            var i = 0
            val maxVal = 8388608.0
            while (i + 2 < length) {
                val b0 = buffer[i].toInt() and 0xFF
                val b1 = buffer[i + 1].toInt() and 0xFF
                val b2 = buffer[i + 2].toInt()
                val sample = (b2 shl 16) or (b1 shl 8) or b0
                val norm = abs(sample / maxVal).coerceIn(0.0, 1.0)
                if (norm > peak) peak = norm
                sumSq += norm * norm
                sampleCount++
                i += 3
            }
        } else {
            var i = 0
            val maxVal = 32768.0
            while (i + 1 < length) {
                val lo = buffer[i].toInt() and 0xFF
                val hi = buffer[i + 1].toInt()
                val sample = (hi shl 8) or lo
                val norm = abs(sample / maxVal).coerceIn(0.0, 1.0)
                if (norm > peak) peak = norm
                sumSq += norm * norm
                sampleCount++
                i += 2
            }
        }

        if (sampleCount == 0) return PcmLevelStats(0f, 0f, -60f)

        val rms = sqrt(sumSq / sampleCount).coerceIn(0.0, 1.0)
        val dbfs = if (rms <= 1e-6) -60f else (20.0 * log10(rms)).toFloat().coerceIn(-60f, 0f)
        val visualRms = ((dbfs + 54f) / 54f).coerceIn(0f, 1f)

        return PcmLevelStats(
            rmsNormalized = visualRms,
            peakNormalized = peak.toFloat(),
            dbfs = dbfs
        )
    }

    private fun buildWavHeader(
        pcmDataSize: Long,
        sampleRate: Int,
        channels: Int,
        bitDepth: Int
    ): ByteArray {
        val byteRate = sampleRate * channels * (bitDepth / 8)
        val blockAlign = channels * (bitDepth / 8)
        val totalDataLen = pcmDataSize + 36L

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen.toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitDepth.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(pcmDataSize.toInt())
        return header.array()
    }

    private fun patchWavHeader(
        wavFile: File,
        pcmDataSize: Long,
        sampleRate: Int,
        channels: Int,
        bitDepth: Int
    ) {
        if (!wavFile.exists() || wavFile.length() < 44L) return
        runCatching {
            RandomAccessFile(wavFile, "rw").use { raf ->
                raf.seek(0L)
                raf.write(buildWavHeader(pcmDataSize, sampleRate, channels, bitDepth))
            }
        }
    }
}
