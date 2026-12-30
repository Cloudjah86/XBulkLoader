package com.xbulkloader.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xbulkloader.MainActivity
import com.xbulkloader.R
import com.xbulkloader.XBulkLoaderApp
import com.xbulkloader.data.db.RunEntity
import com.xbulkloader.data.db.RunStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var currentRunId: Long? = null

    private val container get() = (application as XBulkLoaderApp).container

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val runId = intent.getLongExtra(EXTRA_RUN_ID, -1L)
                val handle = intent.getStringExtra(EXTRA_HANDLE).orEmpty()
                if (runId <= 0L) {
                    stopSelf()
                } else {
                    startRun(runId, handle)
                }
            }
            ACTION_CANCEL -> {
                val runId = intent.getLongExtra(EXTRA_RUN_ID, -1L)
                handleCancel(runId)
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleTimeout()
    }

    override fun onTimeout(startId: Int) {
        handleTimeout()
    }

    override fun onDestroy() {
        activeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun startRun(runId: Long, handle: String) {
        activeJob?.cancel()
        currentRunId = runId
        startForeground(
            NOTIFICATION_ID,
            initialNotification(handle),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )

        val job = scope.launch(start = CoroutineStart.LAZY) {
            val repository = container.repository
            val observer = launch {
                repository.observeRun(runId).filterNotNull().collect { run ->
                    if (run.status.isActive) {
                        notifySafely(buildProgressNotification(run))
                    }
                }
            }
            try {
                val run = repository.getRun(runId)
                if (run != null && run.status.isActive) {
                    container.coordinator.run(runId, run.displayHandle)
                }
                val finalRun = repository.getRun(runId)
                if (finalRun != null && finalRun.status.isSuccess) {
                    notifySafely(buildFinalNotification(finalRun))
                    stopForeground(STOP_FOREGROUND_DETACH)
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                runCatching { repository.markRunInterrupted(runId) }
                stopForeground(STOP_FOREGROUND_REMOVE)
            } finally {
                observer.cancel()
                if (currentRunId == runId) {
                    currentRunId = null
                    activeJob = null
                    stopSelf()
                }
            }
        }
        activeJob = job
        job.start()
    }

    private fun handleCancel(runId: Long) {
        activeJob?.cancel()
        activeJob = null
        currentRunId = null
        scope.launch {
            if (runId > 0L) {
                runCatching { container.repository.cancelRun(runId) }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun handleTimeout() {
        val runId = currentRunId
        currentRunId = null
        activeJob?.cancel()
        activeJob = null
        scope.launch {
            if (runId != null && runId > 0L) {
                runCatching { container.repository.markRunInterrupted(runId) }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Downloads",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Fortschritt von XBulkLoader"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun initialNotification(handle: String): Notification {
        val display = handle.ifBlank { "Konto" }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("XBulkLoader · @$display")
            .setContentText("Erfassung wird vorbereitet …")
            .setContentIntent(openAppIntent())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(0, 0, true)
            .build()
    }

    private fun buildProgressNotification(run: RunEntity): Notification {
        val done = (run.completedCount + run.skippedCount + run.failedCount).coerceAtMost(run.totalCount)
        val failureText = if (run.failedCount > 0) " · ${run.failedCount} Fehler" else ""
        val text = if (run.scanDone || run.status == RunStatus.DOWNLOADING) {
            "Lade herunter: $done/${run.totalCount}$failureText"
        } else {
            "Erfassung läuft · $done/${run.totalCount} geladen"
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("XBulkLoader · @${run.displayHandle}")
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Abbrechen", cancelIntent(run.id))
        if (run.scanDone && run.totalCount > 0) {
            builder.setProgress(run.totalCount, done, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun buildFinalNotification(run: RunEntity): Notification {
        val stored = run.completedCount + run.skippedCount
        val text = if (run.status == RunStatus.COMPLETED_WITH_ERRORS) {
            "Fertig mit Fehlern: ${run.completedCount} geladen, ${run.failedCount} fehlgeschlagen"
        } else {
            "Fertig: $stored Medien in der Galerie"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("XBulkLoader · @${run.displayHandle}")
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setOngoing(false)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setProgress(0, 0, false)
            .build()
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelIntent(runId: Long): PendingIntent {
        val intent = Intent(this, DownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_RUN_ID, runId)
        }
        return PendingIntent.getService(
            this,
            runId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notifySafely(notification: Notification) {
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_START = "com.xbulkloader.action.START_DOWNLOAD"
        const val ACTION_CANCEL = "com.xbulkloader.action.CANCEL_DOWNLOAD"
        const val EXTRA_RUN_ID = "run_id"
        const val EXTRA_HANDLE = "handle"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "xbulkloader_downloads"

        fun start(context: Context, runId: Long, handle: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RUN_ID, runId)
                putExtra(EXTRA_HANDLE, handle)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context, runId: Long) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_RUN_ID, runId)
            }
            runCatching { context.startService(intent) }
        }
    }
}
