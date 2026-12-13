package com.r105opencompanion.app.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.link.ConnectionStatus
import com.r105opencompanion.app.media.MediaSyncState
import com.r105opencompanion.app.osc.CameraFile
import com.r105opencompanion.app.osc.FileKind
import com.r105opencompanion.app.osc.R105Protocol

@Composable
fun GalleryScreen(
    ui: CompanionUiState,
    controller: CameraController,
    onPickSafFolder: () -> Unit,
    onPickMediaFiles: () -> Unit,
    onGoToStitch: () -> Unit,
    onGoToReframe: () -> Unit,
) {
    var channelTab by remember { mutableIntStateOf(if (ui.localMedia.isNotEmpty() && ui.status != ConnectionStatus.CONNECTED) 1 else 0) }

    Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        // Segmented dual-channel switcher
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = channelTab == 0,
                onClick = { channelTab = 0 },
                label = { Text("相機記憶卡 (Wi-Fi · ${ui.files.size})", fontSize = 12.sp) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = channelTab == 1,
                onClick = { channelTab = 1 },
                label = { Text("本機 / OTG 讀卡機 (${ui.localMedia.size})", fontSize = 12.sp) },
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))

        if (channelTab == 0) {
            WifiCameraGallery(
                ui = ui,
                controller = controller,
                onSwitchToOtg = { channelTab = 1 },
            )
        } else {
            LocalSafGallery(
                ui = ui,
                controller = controller,
                onPickSafFolder = onPickSafFolder,
                onPickMediaFiles = onPickMediaFiles,
                onGoToStitch = onGoToStitch,
                onGoToReframe = onGoToReframe,
            )
        }
    }
}

@Composable
private fun WifiCameraGallery(
    ui: CompanionUiState,
    controller: CameraController,
    onSwitchToOtg: () -> Unit,
) {
    var pendingLargeFile by remember { mutableStateOf<CameraFile?>(null) }

    pendingLargeFile?.let { large ->
        val mb = "%.0f MB".format(large.sizeBytes / (1024.0 * 1024.0))
        AlertDialog(
            onDismissRequest = { pendingLargeFile = null },
            title = { Text("影片檔案較大 ($mb)") },
            text = { Text("${large.name} 超過 300 MB，經相機 Wi-Fi 下載並自動縫合需要數分鐘且較耗電。建議改插 USB-C OTG 讀卡機匯入，速度可快數十倍。") },
            confirmButton = {
                Button(onClick = {
                    pendingLargeFile = null
                    controller.openCameraVideoWithAutoStitch(large)
                }) {
                    Text("仍以 Wi-Fi 下載並自動縫合")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingLargeFile = null
                    onSwitchToOtg()
                }) {
                    Text("改用 OTG 讀卡機")
                }
            },
        )
    }

    val triggerVideo: (CameraFile) -> Unit = { file ->
        if (file.sizeBytes > R105Protocol.LARGE_WIFI_VIDEO_WARN_BYTES) {
            pendingLargeFile = file
        } else {
            controller.openCameraVideoWithAutoStitch(file)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("相機記憶卡 (點選即預覽 / 自動縫合)", color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (ui.status == ConnectionStatus.CONNECTED) {
            OutlinedButton(onClick = { controller.refreshFiles() }) {
                Text("重新整理")
            }
        }
    }
    Spacer(Modifier.height(8.dp))

    if (ui.status != ConnectionStatus.CONNECTED) {
        Text("尚未連線至 LG-R105 Wi-Fi。若已改用 USB-C OTG 讀卡機插手機，請點上方「本機 / OTG 讀卡機」。", color = R105Colors.TextMuted)
        return
    }
    if (ui.files.isEmpty()) {
        Text("目前相機記憶卡尚無檔案，或未插入 microSD 卡。", color = R105Colors.TextMuted)
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(ui.files, key = { it.fileUri }) { item ->
            Surface(
                color = R105Colors.Surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, R105Colors.Line),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (item.kind == FileKind.PHOTO) controller.openPhotoInViewer(item)
                        else if (item.kind == FileKind.VIDEO) triggerVideo(item)
                    },
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val badge = if (item.kind == FileKind.PHOTO) "📷 360° 照片" else "🎬 雙魚眼影片（點擊自動縫合播放）"
                            Text(badge, color = R105Colors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(item.name, color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            val mb = "%.2f MB".format(item.sizeBytes / (1024.0 * 1024.0))
                            Text("${item.width}x${item.height} · $mb · ${item.dateTimeZone}", color = R105Colors.TextMuted, fontSize = 12.sp)
                        }
                        Row {
                            if (item.kind == FileKind.PHOTO) {
                                Button(onClick = { controller.openPhotoInViewer(item) }) {
                                    Text("預覽")
                                }
                            } else if (item.kind == FileKind.VIDEO) {
                                Button(onClick = { triggerVideo(item) }) {
                                    Text("▶ 縫合播放", fontSize = 12.sp)
                                }
                            }
                            TextButton(onClick = { controller.deleteCameraFile(item) }) {
                                Text("刪", color = R105Colors.RecRed)
                            }
                        }
                    }
                    if (item.kind == FileKind.VIDEO && item.sizeBytes > R105Protocol.LARGE_WIFI_VIDEO_WARN_BYTES) {
                        Text(
                            "⚠️ 檔案超過 300 MB，建議改插 USB-C OTG 讀卡機至「本機/OTG」高速匯入",
                            color = R105Colors.Warn,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalSafGallery(
    ui: CompanionUiState,
    controller: CameraController,
    onPickSafFolder: () -> Unit,
    onPickMediaFiles: () -> Unit,
    onGoToStitch: () -> Unit,
    onGoToReframe: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPickSafFolder, modifier = Modifier.weight(1f)) {
            Text("📂 選 OTG / SD 資料夾", fontSize = 12.sp)
        }
        OutlinedButton(onClick = onPickMediaFiles, modifier = Modifier.weight(1f)) {
            Text("🎞 選取單檔匯入", fontSize = 12.sp)
        }
    }
    if (ui.savedSafTreeUri != null) {
        TextButton(onClick = { controller.rescanSavedSafTree() }) {
            Text("🔄 重新掃描已授權的 OTG / 資料夾", fontSize = 12.sp)
        }
    }
    Spacer(Modifier.height(6.dp))

    if (ui.localMedia.isEmpty()) {
        Text(
            "尚未匯入雙魚眼原檔。請插上 USB-C OTG 讀卡機點擊上方「選 OTG / SD 資料夾」，或點擊「選取單檔匯入」挑選雙魚眼 MP4。",
            color = R105Colors.TextMuted,
            fontSize = 13.sp,
        )
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(ui.localMedia, key = { it.id }) { item ->
            Surface(
                color = R105Colors.Surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, if (item.state == MediaSyncState.STITCHED_360) R105Colors.Good else R105Colors.Line),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (item.kind == FileKind.VIDEO) controller.openLocalVideoWithAutoStitch(item)
                    },
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.state.label, color = R105Colors.Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(item.name, color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            val mb = "%.2f MB".format(item.sizeBytes / (1024.0 * 1024.0))
                            Text(mb, color = R105Colors.TextMuted, fontSize = 12.sp)
                        }
                    }
                    if (!item.errorText.isNullOrBlank()) {
                        Text(item.errorText, color = R105Colors.RecRed, fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.kind == FileKind.VIDEO) {
                            Button(onClick = { controller.openLocalVideoWithAutoStitch(item) }) {
                                Text(
                                    if (item.state == MediaSyncState.STITCHED_360) "▶ 360° 播放" else "▶ 縫合並播放",
                                    fontSize = 12.sp,
                                )
                            }
                            OutlinedButton(onClick = {
                                controller.generateSeamPreview(item.uriString)
                                onGoToStitch()
                            }) {
                                Text("200% 接縫", fontSize = 12.sp)
                            }
                            if (item.state == MediaSyncState.STITCHED_360 && !item.stitchedUri.isNullOrBlank()) {
                                OutlinedButton(onClick = {
                                    controller.setReframeSource(Uri.parse(item.stitchedUri), "${item.name.substringBeforeLast('.')}_360.mp4")
                                    onGoToReframe()
                                }) {
                                    Text("剪輯", fontSize = 12.sp)
                                }
                            } else if (item.state != MediaSyncState.STITCHED_360) {
                                OutlinedButton(onClick = {
                                    controller.enqueueForStitch(item)
                                    onGoToStitch()
                                }) {
                                    Text("進佇列", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
