package com.tkr.voicestudio.core.engine.waveform

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.tkr.voicestudio.core.engine.audio.AudioTimeRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

data class PlaybackState(
    val loadedFilePath: String = "",
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val skipCutsEnabled: Boolean = true
)

/**
 * Zero-dependency Media3 ExoPlayer wrapper for Stage 1 / Stage 2 / Utilities:
 * - Seamlessly skips over non-destructive Red Cut Regions during playback
 * - Supports instant A/B swap (Raw Master <-> Enhanced Master) while keeping playhead position
 * - Throttles playhead emissions (~30fps only while playing; 0% CPU when paused)
 */
class CutSkippingAudioPlayer(context: Context) {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val exoPlayer: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    @Volatile
    private var mergedCuts: List<AudioTimeRange> = emptyList()

    @Volatile
    private var skipCuts: Boolean = true

    private var tickerJob: Job? = null
    private var loadedPath: String = ""

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val durSec = if (exoPlayer.duration > 0) exoPlayer.duration / 1000.0 else _state.value.durationSec
            val ready = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED
            if (playbackState == Player.STATE_ENDED) {
                exoPlayer.pause()
                stopTicker()
            }
            _state.value = _state.value.copy(
                isReady = ready,
                isPlaying = exoPlayer.isPlaying,
                durationSec = durSec,
                positionSec = (exoPlayer.currentPosition / 1000.0).coerceIn(0.0, max(durSec, 0.0))
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
            if (isPlaying) startTicker() else stopTicker()
        }
    }

    init {
        exoPlayer.addListener(playerListener)
    }

    fun loadFile(file: File, initialPositionSec: Double = 0.0, autoPlay: Boolean = false) {
        mainScope.launch {
            if (!file.exists()) return@launch
            val sameFile = loadedPath == file.absolutePath
            loadedPath = file.absolutePath

            if (!sameFile) {
                val mediaItem = MediaItem.fromUri(Uri.fromFile(file))
                exoPlayer.setMediaItem(mediaItem)
                exoPlayer.prepare()
            }

            val seekMs = max(0L, (initialPositionSec * 1000.0).toLong())
            exoPlayer.seekTo(seekMs)
            exoPlayer.playWhenReady = autoPlay

            _state.value = _state.value.copy(
                loadedFilePath = file.absolutePath,
                positionSec = initialPositionSec
            )
        }
    }

    /**
     * Swaps Raw Master <-> Enhanced Master seamlessly without losing playback position.
     */
    fun swapAssetPreservingPosition(newFile: File) {
        mainScope.launch {
            if (!newFile.exists() || loadedPath == newFile.absolutePath) return@launch
            val wasPlaying = exoPlayer.isPlaying
            val posSec = exoPlayer.currentPosition / 1000.0
            loadFile(newFile, initialPositionSec = posSec, autoPlay = wasPlaying)
        }
    }

    fun setCutRegions(cuts: List<AudioTimeRange>) {
        val sorted = cuts.filter { it.endSec > it.startSec + 0.02 }.sortedBy { it.startSec }
        if (sorted.size <= 1) {
            mergedCuts = sorted
            return
        }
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
        mergedCuts = merged
    }

    fun setSkipCutsEnabled(enabled: Boolean) {
        skipCuts = enabled
        _state.value = _state.value.copy(skipCutsEnabled = enabled)
    }

    fun togglePlayPause() {
        mainScope.launch {
            if (exoPlayer.isPlaying) {
                exoPlayer.pause()
            } else {
                if (exoPlayer.playbackState == Player.STATE_ENDED) {
                    exoPlayer.seekTo(0L)
                }
                val currentSec = exoPlayer.currentPosition / 1000.0
                val jumped = findSkipTarget(currentSec)
                if (jumped != null) {
                    exoPlayer.seekTo((jumped * 1000.0).toLong())
                }
                exoPlayer.play()
            }
        }
    }

    fun play() {
        mainScope.launch {
            val currentSec = exoPlayer.currentPosition / 1000.0
            findSkipTarget(currentSec)?.let { target ->
                exoPlayer.seekTo((target * 1000.0).toLong())
            }
            exoPlayer.play()
        }
    }

    fun pause() {
        mainScope.launch { exoPlayer.pause() }
    }

    fun seekToSec(targetSec: Double) {
        mainScope.launch {
            val dur = if (exoPlayer.duration > 0) exoPlayer.duration / 1000.0 else _state.value.durationSec
            val clamped = if (dur > 0.0) targetSec.coerceIn(0.0, dur) else max(0.0, targetSec)
            exoPlayer.seekTo((clamped * 1000.0).toLong())
            _state.value = _state.value.copy(positionSec = clamped)
        }
    }

    fun release() {
        stopTicker()
        mainScope.launch {
            exoPlayer.removeListener(playerListener)
            exoPlayer.release()
            mainScope.cancel()
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = mainScope.launch {
            while (isActive && exoPlayer.isPlaying) {
                val durSec = if (exoPlayer.duration > 0) exoPlayer.duration / 1000.0 else _state.value.durationSec
                var posSec = exoPlayer.currentPosition / 1000.0

                if (skipCuts && mergedCuts.isNotEmpty()) {
                    val skipTo = findSkipTarget(posSec)
                    if (skipTo != null) {
                        if (durSec > 0.0 && skipTo >= durSec - 0.04) {
                            exoPlayer.pause()
                            exoPlayer.seekTo((durSec * 1000.0).toLong())
                            posSec = durSec
                        } else {
                            exoPlayer.seekTo((skipTo * 1000.0).toLong() + 12L)
                            posSec = skipTo
                        }
                    }
                }

                _state.value = _state.value.copy(
                    positionSec = posSec.coerceIn(0.0, max(durSec, posSec)),
                    durationSec = max(durSec, _state.value.durationSec)
                )
                delay(33L) // ~30fps smooth waveform tracking
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun findSkipTarget(posSec: Double): Double? {
        for (cut in mergedCuts) {
            if (posSec >= cut.startSec && posSec < cut.endSec - 0.02) {
                return cut.endSec
            }
        }
        return null
    }
}
