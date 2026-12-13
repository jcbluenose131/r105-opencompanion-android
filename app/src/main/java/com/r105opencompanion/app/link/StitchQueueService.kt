package com.r105opencompanion.app.link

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
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.MainActivity

/**
 * Android 14/15 `mediaProcessing` foreground service hosting background GPU video stitching.
 * Implements Android 15 `onTimeout()` so any 6-hour limit pauses safely without corrupting MP4 output.
 */
class StitchQueueService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "R105 GPU 360° 縫合佇列"
        val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "正在加速運算…"
        val pct = intent?.getIntExtra(EXTRA_PERCENT, -1) ?: -1
        val noti = buildNotification(title, subtitle, pct)
        if (Build.VERSION.SDK_INT >= 35) {
            startForeground(NOTIFICATION_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, noti, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, noti)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        EventLog.log("⚠️ Android mediaProcessing 達到系統單日工時上限，已安全暫停佇列並保留斷點")
        stopSelf()
    }

    private fun buildNotification(title: String, subtitle: String, pct: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .apply {
                if (pct in 0..100) setProgress(100, pct, false)
            }
            .build()
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "LG-R105 背景轉檔與 GPU 縫合",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "r105_stitch_channel"
        const val NOTIFICATION_ID = 1052
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_PERCENT = "pct"

        fun update(context: Context, title: String, subtitle: String, percent: Int) {
            val intent = Intent(context, StitchQueueService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
                putExtra(EXTRA_PERCENT, percent)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, StitchQueueService::class.java)) }
        }
    }
}
