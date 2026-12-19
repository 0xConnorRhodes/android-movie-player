package com.connor.movieplayer.downloads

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
import com.connor.movieplayer.App
import com.connor.movieplayer.MainActivity
import com.connor.movieplayer.R

/**
 * Foreground service that keeps downloads running with the app in
 * the background and shows progress. The queue itself lives in
 * [DownloadQueue]; this service only owns the notification and the
 * process lifetime. It stops itself when nothing is queued or
 * downloading (paused and failed records do not hold it open).
 */
class DownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Channels exist only on API 26+; on 24/25 NotificationCompat
        // falls back to the pre-channel behavior (no channel, default
        // importance for the builder), which is the intended floor.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val queue = App.get().downloads
        queue.onQueueChanged = { records -> render(records) }
        startForegroundWith(queue.records.value)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val queue = App.get().downloads
        when (intent?.action) {
            ACTION_PAUSE -> intent.getStringExtra(EXTRA_RELPATH)
                ?.let { queue.pause(it) }
            ACTION_CANCEL -> intent.getStringExtra(EXTRA_RELPATH)
                ?.let { queue.cancel(it) }
        }
        render(queue.records.value)
        return START_STICKY
    }

    override fun onDestroy() {
        val queue = App.get().downloads
        if (queue.onQueueChanged != null) queue.onQueueChanged = null
        queue.persistNow()
        super.onDestroy()
    }

    private fun render(records: List<DownloadRecord>) {
        val active = records.filter {
            it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.QUEUED
        }
        if (active.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(active))
    }

    private fun startForegroundWith(records: List<DownloadRecord>) {
        val active = records.filter {
            it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.QUEUED
        }
        val notification = buildNotification(active)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(active: List<DownloadRecord>): Notification {
        val current = active.firstOrNull {
            it.status == DownloadStatus.DOWNLOADING
        } ?: active.firstOrNull()
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (current == null) {
            builder.setContentTitle("Downloads")
        } else {
            val waiting = App.get().downloads.waitingForWifi(current)
            builder.setContentTitle(
                when {
                    waiting -> "Waiting for Wi-Fi"
                    current.status == DownloadStatus.DOWNLOADING -> "Downloading"
                    else -> "Download queued"
                }
            )
            val queuedCount = active.size - 1
            builder.setContentText(
                current.name +
                    if (queuedCount > 0) " (+$queuedCount queued)" else ""
            )
            if (current.size > 0 && !waiting) {
                val percent = (current.bytesDone * 100 / current.size)
                    .toInt().coerceIn(0, 100)
                builder.setProgress(100, percent, false)
                builder.setSubText(
                    "${formatSize(current.bytesDone)} of ${formatSize(current.size)}"
                )
            } else {
                builder.setProgress(0, 0, true)
            }
            builder.addAction(
                0, "Pause",
                actionIntent(ACTION_PAUSE, current.relpath, 1),
            )
            builder.addAction(
                0, "Cancel",
                actionIntent(ACTION_CANCEL, current.relpath, 2),
            )
        }
        return builder.build()
    }

    private fun actionIntent(action: String, relpath: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code,
            Intent(this, DownloadService::class.java)
                .setAction(action)
                .putExtra(EXTRA_RELPATH, relpath),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_PAUSE = "com.connor.movieplayer.downloads.PAUSE"
        private const val ACTION_CANCEL = "com.connor.movieplayer.downloads.CANCEL"
        private const val EXTRA_RELPATH = "relpath"

        fun start(context: Context) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(
                        Intent(context, DownloadService::class.java)
                    )
                } else {
                    context.startService(
                        Intent(context, DownloadService::class.java)
                    )
                }
            }
        }
    }
}
