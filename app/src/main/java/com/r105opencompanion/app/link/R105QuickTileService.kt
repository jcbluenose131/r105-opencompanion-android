package com.r105opencompanion.app.link

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.r105opencompanion.app.MainActivity
import com.r105opencompanion.app.R105App

/**
 * Android Quick Settings Tile ("連線 R105") letting users launch the R105 Wi-Fi connection flow
 * directly from the Samsung One UI notification shade.
 */
class R105QuickTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val status = runCatching { R105App.controller.ui.value.status }.getOrDefault(ConnectionStatus.DISCONNECTED)
        tile.state = if (status == ConnectionStatus.CONNECTED) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (status == ConnectionStatus.CONNECTED) "R105 已連線" else "連線 R105"
        tile.updateTile()
    }

    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_AUTO_CONNECT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                android.app.PendingIntent.getActivity(
                    this,
                    1052,
                    intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
        } else {
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        const val EXTRA_AUTO_CONNECT = "auto_connect_r105"
    }
}
