package com.mochigalbi.catchpopped.recording

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.mochigalbi.catchpopped.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Foreground service that keeps the microphone recording even when the screen is off.
 * Holds a partial wake lock so the CPU stays active.
 */
class RecordingService : Service() {

    private val recorder = WavRecorder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var levelJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val path = intent.getStringExtra(EXTRA_FILE)
                    ?: return START_NOT_STICKY.also { stopSelf() }
                startForeground(
                    NOTIFICATION_ID,
                    notification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
                if (wakeLock == null) {
                    wakeLock = getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CatchPopped:recording")
                        .apply { acquire(MAX_RECORDING_MS) }
                }
                val ok = recorder.start(File(path))
                _started.value = ok
                if (ok) {
                    levelJob = scope.launch {
                        recorder.level.collect { _level.value = it }
                    }
                } else {
                    stopSelf()
                }
            }
            ACTION_STOP -> stopAndClean()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopAndClean()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopAndClean() {
        recorder.stop()
        levelJob?.cancel()
        levelJob = null
        _level.value = 0f
        _started.value = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        stopSelf()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentTitle("Recording")
        .setContentText("Tap to return to the app.")
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
        )
        .build()

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_FILE = "file"
        private const val MAX_RECORDING_MS = 2 * 60 * 60 * 1000L

        private val _level = MutableStateFlow(0f)
        val level: StateFlow<Float> = _level.asStateFlow()

        private val _started = MutableStateFlow<Boolean?>(null)
        val started: StateFlow<Boolean?> = _started.asStateFlow()

        fun startRecording(context: Context, file: File) {
            context.startForegroundService(
                Intent(context, RecordingService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_FILE, file.absolutePath)
            )
        }

        fun stopRecording(context: Context) {
            context.startService(
                Intent(context, RecordingService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
