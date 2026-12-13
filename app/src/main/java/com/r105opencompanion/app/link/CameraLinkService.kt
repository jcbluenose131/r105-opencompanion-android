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
import com.r105opencompanion.app.MainActivity
import com.r105opencompanion.app.R105App

/**
 * ConnectedDevice foreground service keeping the R105 OSC session alive in background/screen-off
 * and providing one-tap Lock-Screen Remote actions ([錄影/停止], [拍照], [斷開]).
 */
class CameraLinkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_RECORD -> {
                R105App.controller.toggleVideoRecording()
                return START_STICKY
            }
            ACTION_TAKE_PHOTO -> {
                R105App.controller.takePhoto()
                return START_STICKY
            }
            ACTION_DISCONNECT -> {
                R105App.controller.disconnect()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "LG-R105 已連線"
        val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: "待命中 · 點擊操作或鎖屏遙控"
        val isRec = intent?.getBooleanExtra(EXTRA_RECORDING, false) ?: false
        val notification = buildNotification(title, subtitle, isRec)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    private fun buildNotification(title: String, subtitle: String, isRecording: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val recLabel = if (isRecording) "■ 停止錄影" else "● 開始錄影"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, recLabel, servicePendingIntent(2, ACTION_TOGGLE_RECORD))
            .addAction(0, "📷 拍照", servicePendingIntent(3, ACTION_TAKE_PHOTO))
            .addAction(0, "斷開", servicePendingIntent(4, ACTION_DISCONNECT))
            .build()
    }

    private fun servicePendingIntent(reqCode: Int, action: String): PendingIntent =
        PendingIntent.getService(
            this,
            reqCode,
            Intent(this, CameraLinkService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "LG-R105 相機連線與鎖屏遙控",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "r105_link_channel"
        const val NOTIFICATION_ID = 1051
        const val ACTION_TOGGLE_RECORD = "com.r105opencompanion.ACTION_TOGGLE_RECORD"
        const val ACTION_TAKE_PHOTO = "com.r105opencompanion.ACTION_TAKE_PHOTO"
        const val ACTION_DISCONNECT = "com.r105opencompanion.ACTION_DISCONNECT"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_RECORDING = "recording"

        fun update(context: Context, title: String, subtitle: String, isRecording: Boolean) {
            val intent = Intent(context, CameraLinkService::class.java).apply {
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
                putExtra(EXTRA_RECORDING, isRecording)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, CameraLinkService::class.java)) }
        }
    }
}
