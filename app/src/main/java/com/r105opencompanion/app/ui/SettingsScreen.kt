package com.r105opencompanion.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState

@Composable
fun SettingsScreen(
    ui: CompanionUiState,
    controller: CameraController,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("拍攝保護與遙控設定", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                SettingSwitchRow(
                    title = "20 分鐘防斷錄自動續錄看門狗",
                    subtitle = "於 ${ui.watchdogLimitSec / 60} 分 ${ui.watchdogLimitSec % 60} 秒自動安全存檔並接續下一段",
                    checked = ui.watchdogEnabled,
                    onCheckedChange = { controller.setWatchdog(it, ui.watchdogLimitSec) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(600 to "10m", 1155 to "19m15s", 1180 to "19m40s").forEach { (sec, label) ->
                        FilterChip(
                            selected = ui.watchdogLimitSec == sec,
                            onClick = { controller.setWatchdog(ui.watchdogEnabled, sec) },
                            label = { Text(label) },
                        )
                    }
                }
                SettingSwitchRow(
                    title = "下載照片自動寫入 GPS 與 GPano 標籤",
                    subtitle = "讓 S25 Ultra 三星相簿可直接 360° 互動並依地點分類",
                    checked = ui.attachPhoneGps,
                    onCheckedChange = { controller.setAttachPhoneGps(it) },
                )
                SettingSwitchRow(
                    title = "音量鍵實體快門",
                    subtitle = "連線狀態下，音量＋拍照、音量－啟停錄影",
                    checked = ui.volumeShutterEnabled,
                    onCheckedChange = { controller.setVolumeShutter(it) },
                )
            }
        }

        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Samsung One UI 7 / 8 防斷線必做設定", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "為避免長時間錄影時被三星省電機制休眠斷開，請將本 App 設為「不受限制」或「永不休眠應用程式」，並關閉 Wi-Fi 自動切換行動數據。",
                    color = R105Colors.TextMuted,
                    fontSize = 12.sp,
                )
                OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.fillMaxWidth()) {
                    Text("開啟電池不受限制清單")
                }
                OutlinedButton(onClick = onOpenAppSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("開啟 R105 OpenCompanion 應用程式資訊")
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = R105Colors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = R105Colors.TextMuted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
