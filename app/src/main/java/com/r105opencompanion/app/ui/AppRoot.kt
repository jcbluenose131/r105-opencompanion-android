package com.r105opencompanion.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.link.ConnectionStatus

@Composable
fun AppRoot(
    controller: CameraController,
    onRequestCompanionPair: () -> Unit,
    onPickSafFolder: () -> Unit,
    onPickMediaFiles: () -> Unit,
    onPick360VideoForReframe: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onCopyDiagnostics: (String) -> Unit,
) {
    val ui by controller.ui.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    val borderColor = if (ui.state.isRecording) R105Colors.RecRed else Color.Transparent

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(R105Colors.Bg)
            .border(width = if (ui.state.isRecording) 3.dp else 0.dp, color = borderColor)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Scaffold(
            containerColor = R105Colors.Bg,
            bottomBar = {
                if (ui.viewerPhotoBytes == null && ui.playerVideoUri == null) {
                    NavigationBar(containerColor = R105Colors.Surface) {
                        val itemColors = NavigationBarItemDefaults.colors(
                            selectedIconColor = R105Colors.Accent,
                            selectedTextColor = R105Colors.Accent,
                            unselectedIconColor = R105Colors.TextMuted,
                            unselectedTextColor = R105Colors.TextMuted,
                            indicatorColor = R105Colors.Surface2,
                        )
                        NavigationBarItem(
                            selected = tab == 0,
                            onClick = { tab = 0 },
                            icon = { Icon(Icons.Filled.CameraAlt, contentDescription = "遙控") },
                            label = { Text("遙控", fontSize = 11.sp) },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = tab == 1,
                            onClick = {
                                tab = 1
                                if (ui.status == ConnectionStatus.CONNECTED) controller.refreshFiles()
                            },
                            icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = "相簿") },
                            label = { Text("相簿", fontSize = 11.sp) },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = tab == 2,
                            onClick = {
                                tab = 2
                                controller.refreshDeviceHealth()
                            },
                            icon = { Icon(Icons.Filled.AutoFixHigh, contentDescription = "縫合") },
                            label = { Text("縫合", fontSize = 11.sp) },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = tab == 3,
                            onClick = {
                                tab = 3
                                controller.refreshStitchedVideos()
                            },
                            icon = { Icon(Icons.Filled.Movie, contentDescription = "剪輯") },
                            label = { Text("剪輯", fontSize = 11.sp) },
                            colors = itemColors,
                        )
                        NavigationBarItem(
                            selected = tab == 4,
                            onClick = { tab = 4 },
                            icon = { Icon(Icons.Filled.Build, contentDescription = "工具") },
                            label = { Text("工具", fontSize = 11.sp) },
                            colors = itemColors,
                        )
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (ui.viewerPhotoBytes != null && ui.viewerPhotoFile != null) {
                    ViewerScreen(
                        file = ui.viewerPhotoFile!!,
                        jpegBytes = ui.viewerPhotoBytes!!,
                        onBack = { controller.closeViewer() },
                        onSaveToGallery = { controller.saveViewerPhotoToGallery() },
                    )
                } else if (!ui.playerVideoUri.isNullOrBlank()) {
                    Video360PlayerScreen(
                        videoUriString = ui.playerVideoUri!!,
                        videoName = ui.playerVideoName,
                        onBack = { controller.closeVideoPlayer() },
                        onGoToReframe = {
                            controller.closeVideoPlayer()
                            tab = 3
                        },
                    )
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        TopStatusBar(ui = ui, onDisconnect = { controller.disconnect() })
                        val notice = ui.lastError ?: ui.bannerMessage
                        if (!notice.isNullOrBlank()) {
                            Surface(
                                color = if (ui.lastError != null) Color(0xFF3A1618) else Color(0xFF14243A),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (ui.lastError != null) R105Colors.RecRed else R105Colors.Accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = notice,
                                        color = R105Colors.Text,
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = { controller.clearBanner() }) {
                                        Text("關閉", color = R105Colors.Accent)
                                    }
                                }
                            }
                        }

                        Box(modifier = Modifier.weight(1f)) {
                            when (tab) {
                                0 -> CaptureScreen(
                                    ui = ui,
                                    controller = controller,
                                    onPairClick = onRequestCompanionPair,
                                )
                                1 -> GalleryScreen(
                                    ui = ui,
                                    controller = controller,
                                    onPickSafFolder = onPickSafFolder,
                                    onPickMediaFiles = onPickMediaFiles,
                                    onGoToStitch = { tab = 2 },
                                    onGoToReframe = { tab = 3 },
                                )
                                2 -> StitchScreen(
                                    ui = ui,
                                    controller = controller,
                                    onPickMediaFiles = onPickMediaFiles,
                                )
                                3 -> ReframeScreen(
                                    ui = ui,
                                    controller = controller,
                                    onPick360Video = onPick360VideoForReframe,
                                )
                                4 -> ToolsScreen(
                                    ui = ui,
                                    controller = controller,
                                    onOpenBatterySettings = onOpenBatterySettings,
                                    onOpenAppSettings = onOpenAppSettings,
                                    onCopyDiagnostics = onCopyDiagnostics,
                                )
                            }
                        }
                    }
                }

                if (ui.isBusy) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x99000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = R105Colors.Surface,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, R105Colors.Line),
                        ) {
                            Row(
                                modifier = Modifier.padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(color = R105Colors.Accent)
                                Spacer(Modifier.width(16.dp))
                                Text(ui.busyText.ifBlank { "處理中…" }, color = R105Colors.Text)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopStatusBar(
    ui: CompanionUiState,
    onDisconnect: () -> Unit,
) {
    Surface(color = R105Colors.Surface, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (ui.status == ConnectionStatus.CONNECTED) {
                        "${ui.info.model}${if (ui.isMockMode) " (Mock)" else ""}"
                    } else {
                        "R105 OpenCompanion"
                    },
                    color = R105Colors.Text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val statusLabel = when (ui.status) {
                    ConnectionStatus.DISCONNECTED -> "未連線 · 開機後像滑鼠雙擊「電源+快門」開 Wi-Fi"
                    ConnectionStatus.CONNECTING -> "連線中…"
                    ConnectionStatus.ERROR -> "連線失敗"
                    ConnectionStatus.CONNECTED -> {
                        val bat = ui.state.batteryLevel?.let { "${(it * 100).toInt()}%" } ?: "--"
                        val remMin = if (ui.options.remainingVideoMinutes >= 0) " · SD ${ui.options.remainingVideoMinutes}m" else ""
                        val rec = if (ui.state.isRecording) "● 錄影 ${ui.state.recordedTimeSec}s" else "待命"
                        "電量 $bat$remMin · $rec · 看門狗 ${ui.watchdogLimitSec / 60}m"
                    }
                }
                Text(
                    text = statusLabel,
                    color = if (ui.state.isRecording) R105Colors.RecRed else R105Colors.TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (ui.status == ConnectionStatus.CONNECTED || ui.status == ConnectionStatus.CONNECTING) {
                Button(
                    onClick = onDisconnect,
                    colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Surface2),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("斷開", color = R105Colors.Text, fontSize = 12.sp)
                }
            }
        }
    }
}
