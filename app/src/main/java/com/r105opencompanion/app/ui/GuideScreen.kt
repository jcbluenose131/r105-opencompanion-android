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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState

@Composable
fun GuideScreen(
    ui: CompanionUiState,
    controller: CameraController,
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
                        "• 預設熱點密碼：00 + SSID 最後六碼（例 00E64343）\n" +
                        "• 實體錄影上限：單檔 20 分鐘；本 App 內建 19m15s 自動接續",
                    color = R105Colors.TextMuted,
                    fontSize = 13.sp,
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
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("OSC 通訊日誌 (${logs.size})", color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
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
