package com.r105opencompanion.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.r105opencompanion.app.link.CompanionWifi
import com.r105opencompanion.app.link.ConnectionStatus
import com.r105opencompanion.app.ui.AppRoot
import com.r105opencompanion.app.ui.R105Theme

class MainActivity : ComponentActivity() {
    private val companionLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val found = CompanionWifi.found(result.data)
                if (found?.ssid != null) {
                    R105App.controller.connectViaWifiSpecifier(found.ssid, found.bssid)
                } else {
                    R105App.controller.connectViaWifiSpecifier()
                }
            }
        }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestRecommendedPermissions()

        setContent {
            R105Theme {
                AppRoot(
                    controller = R105App.controller,
                    onRequestCompanionPair = {
                        CompanionWifi.associate(
                            context = this,
                            onConfirm = { sender ->
                                companionLauncher.launch(IntentSenderRequest.Builder(sender).build())
                            },
                            onFailure = { msg ->
                                Toast.makeText(this, "Wi-Fi 搜尋：$msg", Toast.LENGTH_SHORT).show()
                            },
                        )
                    },
                    onOpenBatterySettings = {
                        runCatching {
                            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }.onFailure { openAppDetails() }
                    },
                    onOpenAppSettings = { openAppDetails() },
                    onCopyDiagnostics = { json ->
                        val cm = getSystemService(ClipboardManager::class.java)
                        cm.setPrimaryClip(ClipData.newPlainText("R105 Diagnostics", json))
                        Toast.makeText(this, "已複製 OSC 診斷 JSON 到剪貼簿", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val ui = R105App.controller.ui.value
        if (ui.status == ConnectionStatus.CONNECTED && ui.volumeShutterEnabled && event?.repeatCount == 0) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    R105App.controller.takePhoto()
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    R105App.controller.toggleVideoRecording()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun openAppDetails() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        startActivity(intent)
    }

    private fun requestRecommendedPermissions() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }
}
