package com.tkr.voicestudio.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class BackgroundJobState(
    val isRunning: Boolean = false,
    val title: String = "",
    val statusText: String = "",
    val progress: Float = 0f,
    val indeterminate: Boolean = false
)

/**
 * Coordinates long-running FFmpeg / Cloud STT tasks inside a Foreground Service
 * so Android/HyperOS does not kill processing if the screen locks or the user switches apps.
 */
object AudioJobCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(BackgroundJobState())
    val state: StateFlow<BackgroundJobState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var cancelCallback: (() -> Unit)? = null

    fun launchProtectedJob(
        context: Context,
        title: String,
        initialStatus: String = "Processing...",
        indeterminate: Boolean = false,
        onCancelHook: (() -> Unit)? = null,
        block: suspend (updateProgress: (Float, String) -> Unit) -> Unit
    ): Job {
        cancelActiveJob()
        cancelCallback = onCancelHook

        _state.value = BackgroundJobState(
            isRunning = true,
            title = title,
            statusText = initialStatus,
            progress = 0f,
            indeterminate = indeterminate
        )

        AudioProcessingService.startOrUpdate(context, title, initialStatus, 0f, indeterminate)

        val job = scope.launch {
            var lastNotifyMs = 0L
            try {
                block { progress, status ->
                    val clamped = progress.coerceIn(0f, 1f)
                    _state.value = _state.value.copy(
                        isRunning = true,
                        statusText = status,
                        progress = clamped,
                        indeterminate = false
                    )
                    val now = System.currentTimeMillis()
                    if (now - lastNotifyMs >= 250L || clamped >= 0.99f) {
                        lastNotifyMs = now
                        AudioProcessingService.startOrUpdate(context, title, status, clamped, false)
                    }
                }
            } finally {
                _state.value = BackgroundJobState(isRunning = false)
                cancelCallback = null
                AudioProcessingService.stop(context)
            }
        }
        activeJob = job
        return job
    }

    fun cancelActiveJob() {
        runCatching { cancelCallback?.invoke() }
        activeJob?.cancel()
        activeJob = null
        cancelCallback = null
        _state.value = BackgroundJobState(isRunning = false)
    }
}

class AudioProcessingService : Service() {

    companion object {
        private const val CHANNEL_ID = "tkr_voice_audio_processing"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_UPDATE = "com.tkr.voicestudio.action.UPDATE_JOB"
        private const val ACTION_STOP = "com.tkr.voicestudio.action.STOP_JOB"
        private const val ACTION_CANCEL = "com.tkr.voicestudio.action.CANCEL_JOB"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_STATUS = "extra_status"
        private const val EXTRA_PROGRESS = "extra_progress"
        private const val EXTRA_INDETERMINATE = "extra_indeterminate"

        fun startOrUpdate(
            context: Context,
            title: String,
            status: String,
            progress: Float,
            indeterminate: Boolean
        ) {
            val intent = Intent(context, AudioProcessingService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_STATUS, status)
                putExtra(EXTRA_PROGRESS, progress)
                putExtra(EXTRA_INDETERMINATE, indeterminate)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AudioProcessingService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                AudioJobCoordinator.cancelActiveJob()
                stopForegroundCompat()
                stopSelf()
            }
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "TKR Voice Studio"
                val status = intent?.getStringExtra(EXTRA_STATUS) ?: "Processing audio..."
                val progress = intent?.getFloatExtra(EXTRA_PROGRESS, 0f) ?: 0f
                val indeterminate = intent?.getBooleanExtra(EXTRA_INDETERMINATE, false) ?: false

                val notification = buildNotification(title, status, progress, indeterminate)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(
        title: String,
        status: String,
        progress: Float,
        indeterminate: Boolean
    ): Notification {
        val cancelIntent = Intent(this, AudioProcessingService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            101,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val percent = (progress * 100f).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(if (indeterminate) status else "$status ($percent%)")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, indeterminate)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Audio Processing & Transcription",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps FFmpeg rendering and STT active while screen is off."
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }
}
