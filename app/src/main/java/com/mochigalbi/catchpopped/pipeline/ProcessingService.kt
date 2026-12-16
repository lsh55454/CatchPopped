package com.mochigalbi.catchpopped.pipeline

import android.app.Notification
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
import kotlinx.coroutines.launch

/**
 * Keeps the process and CPU alive while [IdeaProcessor] works (screen off, app in the
 * background), and shows the current step in its notification.
 * Does no work itself; stops when [IdeaProcessor.active] turns false.
 */
class ProcessingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val processor by lazy { IdeaProcessor.get(this) }
    private var watcher: Job? = null
    private var lastStartId = 0
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Processing", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must be called first: the system kills the app if a started foreground service
        // does not call startForeground in time.
        startForeground(
            NOTIFICATION_ID,
            notification(processor.progress.value),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        lastStartId = startId
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CatchPopped:processing")
                .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        }
        if (watcher == null) {
            watcher = scope.launch {
                launch {
                    // stopSelf(id) is ignored if a newer start arrived in the meantime.
                    processor.active.collect { active ->
                        if (!active) stopSelf(lastStartId)
                    }
                }
                val manager = getSystemService(NotificationManager::class.java)
                processor.progress.collect { progress ->
                    // Empty means the work ended and the service is stopping; posting then
                    // could leave the notification behind.
                    if (progress.isNotEmpty()) manager.notify(NOTIFICATION_ID, notification(progress))
                }
            }
        }
        // If the process is killed, interrupted ideas are marked as failed; nothing to resume.
        return START_NOT_STICKY
    }

    /** Android 15 limits data sync services to 6 hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Shows the oldest running step, with a progress bar. */
    private fun notification(progress: Map<Long, IdeaProcessor.Progress>): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            )
        val current = progress.values.firstOrNull()
            ?: return builder.setContentTitle("Processing ideas").build()
        val counted = current.total > 0
        return builder
            .setContentTitle(if (counted) "${current.step} · ${current.done}/${current.total}" else current.step)
            .setContentText(
                if (progress.size > 1) "${progress.size} tasks running" else "Results appear in the list when done."
            )
            .setProgress(current.total, current.done, !counted)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "processing"
        private const val NOTIFICATION_ID = 1
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L

        /** Returns false if the system refused; processing then runs only while the app is open. */
        fun start(context: Context): Boolean = runCatching {
            context.startForegroundService(Intent(context, ProcessingService::class.java))
        }.isSuccess
    }
}
