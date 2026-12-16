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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.mochigalbi.catchpopped.MainActivity
import com.mochigalbi.catchpopped.data.Idea
import com.mochigalbi.catchpopped.data.IdeaRepository
import com.mochigalbi.catchpopped.data.IdeaStatus
import com.mochigalbi.catchpopped.pipeline.IdeaProcessor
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
 *
 * Its notification works like a voice recorder's: a running timer, Save and Cancel. Saving
 * happens here, not in the record screen, so the buttons work while the app is in the
 * background.
 */
class RecordingService : Service() {

    private val recorder = WavRecorder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var levelJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    /** The recording in progress: idea id, file and start time (elapsed realtime). */
    private var session: Session? = null

    private class Session(val id: Long, val file: File, val startedAt: Long, val startedAtWall: Long)

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(EXTRA_ID, 0L) ?: 0L
        when (intent?.action) {
            ACTION_START -> {
                // startForeground must come first, even when the start is refused.
                startForeground(
                    NOTIFICATION_ID,
                    notification(session?.startedAtWall ?: System.currentTimeMillis()),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
                val path = intent.getStringExtra(EXTRA_FILE)
                // A second start while recording keeps the first recording.
                if (path != null && session == null) start(id, File(path))
            }
            // Requests for a recording that already ended (a stale notification, the screen
            // closing after Save) are ignored.
            ACTION_SAVE -> if (session?.id == id) save()
            ACTION_CANCEL -> if (session?.id == id) cancel()
        }
        if (session == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun start(id: Long, file: File) {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CatchPopped:recording")
                .apply { acquire(MAX_RECORDING_MS) }
        }
        file.parentFile?.mkdirs()
        val ok = recorder.start(file)
        _started.value = ok
        if (!ok) {
            // The record screen stays open to show the error; leaving it ends nothing here.
            file.delete()
            releaseWakeLock()
            return
        }
        val now = System.currentTimeMillis()
        session = Session(id, file, SystemClock.elapsedRealtime(), now)
        // Same notification, now with the timer counting from the real start.
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(now))
        levelJob = scope.launch {
            recorder.level.collect { _level.value = it }
        }
    }

    /** Stops and keeps the recording as a new idea, which is then processed. */
    private fun save() {
        val current = session ?: return
        val durationMs = SystemClock.elapsedRealtime() - current.startedAt
        recorder.stop()
        if (durationMs < MIN_RECORDING_MS) {
            current.file.delete()
        } else {
            IdeaRepository.get(this).add(
                Idea(
                    id = current.id,
                    createdAt = current.id,
                    durationMs = durationMs,
                    transcript = "",
                    audioPath = current.file.absolutePath,
                    status = IdeaStatus.PROCESSING,
                )
            )
            IdeaProcessor.get(this).process(current.id)
        }
        finish(current.id)
    }

    /** Stops and deletes the recording. */
    private fun cancel() {
        val current = session ?: return
        recorder.stop()
        current.file.delete()
        finish(current.id)
    }

    private fun finish(id: Long) {
        session = null
        levelJob?.cancel()
        levelJob = null
        _level.value = 0f
        _started.value = null
        _ended.value = id
        releaseWakeLock()
        stopSelf()
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        // Destroyed while recording: handled like Cancel.
        cancel()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Timer counting from [startedAtWall], and Save / Cancel for the current recording. */
    private fun notification(startedAtWall: Long): android.app.Notification {
        val id = session?.id
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Recording")
            .setContentText("Save when you finish speaking.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(startedAtWall)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            )
        if (id != null) {
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", action(ACTION_CANCEL, id))
            builder.addAction(android.R.drawable.ic_menu_save, "Save", action(ACTION_SAVE, id))
        }
        return builder.build()
    }

    private fun action(name: String, id: Long): PendingIntent =
        PendingIntent.getService(
            this,
            if (name == ACTION_SAVE) REQUEST_SAVE else REQUEST_CANCEL,
            Intent(this, RecordingService::class.java).setAction(name).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_START = "start"
        private const val ACTION_SAVE = "save"
        private const val ACTION_CANCEL = "cancel"
        private const val EXTRA_FILE = "file"
        private const val EXTRA_ID = "id"
        private const val REQUEST_SAVE = 1
        private const val REQUEST_CANCEL = 2
        private const val MAX_RECORDING_MS = 2 * 60 * 60 * 1000L

        /** Shorter recordings are dropped on save; the record screen enables Save after this. */
        const val MIN_RECORDING_MS = 500L

        private val _level = MutableStateFlow(0f)
        val level: StateFlow<Float> = _level.asStateFlow()

        /** Null while idle or starting, true while recording, false if the microphone failed. */
        private val _started = MutableStateFlow<Boolean?>(null)
        val started: StateFlow<Boolean?> = _started.asStateFlow()

        /** Id of the last recording that ended (saved, cancelled or failed), so its screen closes. */
        private val _ended = MutableStateFlow(0L)
        val ended: StateFlow<Long> = _ended.asStateFlow()

        fun startRecording(context: Context, id: Long, file: File) {
            // Clears a failure left by the previous attempt.
            _started.value = null
            context.startForegroundService(
                Intent(context, RecordingService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_ID, id)
                    .putExtra(EXTRA_FILE, file.absolutePath)
            )
        }

        /** Stops recording [id] and keeps it as a new idea. */
        fun save(context: Context, id: Long) = send(context, ACTION_SAVE, id)

        /** Stops recording [id] and deletes it. */
        fun cancel(context: Context, id: Long) = send(context, ACTION_CANCEL, id)

        private fun send(context: Context, action: String, id: Long) {
            runCatching {
                context.startService(
                    Intent(context, RecordingService::class.java).setAction(action).putExtra(EXTRA_ID, id)
                )
            }
        }
    }
}
