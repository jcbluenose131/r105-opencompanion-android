package com.r105opencompanion.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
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
import com.r105opencompanion.app.link.R105QuickTileService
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

    private val safFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
            if (treeUri != null) R105App.controller.scanSafTree(treeUri)
        }

    private val mediaImportLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) R105App.controller.importLocalUris(uris)
        }

    private val reframePickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val name = queryDisplayName(uri) ?: "r105_360.mp4"
                R105App.controller.setReframeSource(uri, name)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestRecommendedPermissions()
        handleIntentAction(intent)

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
                    onPickSafFolder = { safFolderLauncher.launch(null) },
                    onPickMediaFiles = { mediaImportLauncher.launch(arrayOf("video/mp4", "image/jpeg")) },
                    onPick360VideoForReframe = { reframePickerLauncher.launch(arrayOf("video/mp4")) },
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentAction(intent)
    }

    private fun handleIntentAction(intent: Intent?) {
        if (intent?.getBooleanExtra(R105QuickTileService.EXTRA_AUTO_CONNECT, false) == true) {
            R105App.controller.connectViaWifiSpecifier()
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

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return uri.lastPathSegment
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
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.READ_MEDIA_IMAGES)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.toTypedArray()
        permissionLauncher.launch(perms)
    }
}
