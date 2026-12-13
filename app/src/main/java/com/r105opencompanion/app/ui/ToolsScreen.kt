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
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.link.ConnectionStatus

@Composable
fun ToolsScreen(
    ui: CompanionUiState,
    controller: CameraController,
    onOpenBatterySettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onCopyDiagnostics: (String) -> Unit,
) {
    val logs by EventLog.lines.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Live Camera Maintenance & Preview Mode
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("相機時鐘、休眠與預覽模式", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                ToolSwitchRow(
                    title = "嘗試 UDP 1234 15fps 串流預覽（實驗性）",
                    subtitle = "關閉時預設採用最穩定的 HTTP 相容即時預覽；部分 R105 韌體不支援 UDP 串流",
                    checked = ui.useUdpLiveView,
                    onCheckedChange = { controller.setUseUdpLiveView(it) },
                )
                if (ui.status == ConnectionStatus.CONNECTED) {
                    OutlinedButton(onClick = { controller.syncClockNow() }, modifier = Modifier.fillMaxWidth()) {
                        Text("⏱ 手動重新校正相機精確時區 (${ui.options.dateTimeZone.ifBlank { "尚未讀取" }})")
                    }
                    Text("相機待機自動休眠 (${ui.options.sleepDelaySec} 秒)", color = R105Colors.TextMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(180 to "3m", 300 to "5m", 1800 to "30m", 0 to "不休眠").forEach { (sec, label) ->
                            FilterChip(
                                selected = ui.options.sleepDelaySec == sec,
                                onClick = { controller.setSleepDelay(sec) },
                                label = { Text(label, fontSize = 11.sp) },
                            )
                        }
                    }
                } else {
                    Text("連線至 LG-R105 後可即時設定相機睡眠與校正內部時鐘。", color = R105Colors.TextMuted, fontSize = 12.sp)
                }
            }
        }

        // 2. Shooting Safety & Watchdog Settings
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("拍攝保護與遙控設定", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                ToolSwitchRow(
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
                ToolSwitchRow(
                    title = "自動寫入 GPS 與 360° 全景標籤 (GPano / Spatial)",
                    subtitle = "幫照片與影片貼上 360° 辨識標籤，讓三星相簿／Google 相簿／YouTube 自動以全景模式開啟",
                    checked = ui.attachPhoneGps,
                    onCheckedChange = { controller.setAttachPhoneGps(it) },
                )
                ToolSwitchRow(
                    title = "音量鍵實體快門",
                    subtitle = "連線狀態下，音量＋拍照、音量－啟停錄影",
                    checked = ui.volumeShutterEnabled,
                    onCheckedChange = { controller.setVolumeShutter(it) },
                )
            }
        }

        // 3. Samsung One UI Anti-Kill Settings
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Samsung One UI 7 / 8 防斷線與背景縫合設定", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "為避免長時間錄影或 GPU 縫合佇列被系統中斷，請將本 App 設為「不受限制」，並保持 S25 Ultra 與相機專屬直連。",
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

        // 4. Hardware Quick Guide
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("LG 360 CAM 實體按鍵與燈號速查", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "• 開關機：側面電源鍵長按 1 秒（開機綠燈亮）\n" +
                        "• 離線拍照：短按正面大圓快門鍵（嗶一聲拍 16MP）\n" +
                        "• 離線錄影：長按正面大圓快門鍵約 2 秒（紅燈閃爍）\n" +
                        "• 開啟 Wi-Fi：拔除 USB 開機下，像滑鼠雙擊一樣 0.5 秒內『喀喀』同時連按兩下電源＋快門（藍燈閃一下即開啟熱點，不需持續閃爍）\n" +
                        "• 預設熱點密碼：00 + SSID 最後六碼（例 00XXXXXX）\n" +
                        "• 實體錄影上限：單檔 20 分鐘；本 App 內建 19m15s 自動接續，或支援「脫機盲錄」",
                    color = R105Colors.TextMuted,
                    fontSize = 13.sp,
                )
            }
        }

        // 5. OSC Log & Diagnostic Export
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("系統與 OSC 日誌 (${logs.size})", color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Button(onClick = { onCopyDiagnostics(controller.exportDiagnosticJson()) }) {
                        Text("複製診斷 JSON")
                    }
                }
                Text(
                    text = if (logs.isEmpty()) "尚無事件紀錄" else logs.takeLast(30).joinToString("\n"),
                    color = R105Colors.TextMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun ToolSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = R105Colors.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = R105Colors.TextMuted, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
