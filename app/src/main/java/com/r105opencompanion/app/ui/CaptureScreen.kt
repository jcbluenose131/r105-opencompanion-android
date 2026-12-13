package com.r105opencompanion.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.link.ConnectionStatus
import com.r105opencompanion.app.osc.R105Protocol

@Composable
fun CaptureScreen(
    ui: CompanionUiState,
    controller: CameraController,
    onPairClick: () -> Unit,
) {
    if (ui.status != ConnectionStatus.CONNECTED) {
        DisconnectedPanel(ui = ui, controller = controller, onPairClick = onPairClick)
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top half: Live View / Seam Guide card
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, if (ui.state.isRecording) R105Colors.RecRed else R105Colors.Line),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val frame = ui.previewFrame
                if (frame != null && ui.isLivePreviewActive) {
                    val bmp = remember(frame) { BitmapFactory.decodeByteArray(frame, 0, frame.size) }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "即時雙魚眼預覽",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(20.dp),
                    ) {
                        Text(
                            text = if (ui.state.isRecording) "● 正在錄製 360° 5.1 聲道影片" else "預覽待機（省電不發熱）",
                            color = if (ui.state.isRecording) R105Colors.RecRed else R105Colors.Text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (ui.state.isRecording) {
                                "已錄製 ${ui.state.recordedTimeSec} 秒 · 看門狗將自動於 ${ui.watchdogLimitSec / 60}m${ui.watchdogLimitSec % 60}s 安全分段續錄"
                            } else {
                                "已自動關閉即時串流以節電降溫，需要構圖時可點下方「5 秒預覽」確認視野。"
                            },
                            color = R105Colors.TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }

                if (ui.showSeamGuide) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val midX = size.width / 2f
                        drawLine(
                            color = Color(0x9900E5FF),
                            start = Offset(midX, 0f),
                            end = Offset(midX, size.height),
                            strokeWidth = 3f,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Quick exposure / preview chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { controller.toggleLivePreview(peekSeconds = 5) },
                modifier = Modifier.weight(1f),
            ) {
                Text(if (ui.isLivePreviewActive) "關閉預覽" else "5 秒預覽")
            }
            OutlinedButton(
                onClick = { controller.setShowSeamGuide(!ui.showSeamGuide) },
                modifier = Modifier.weight(1f),
            ) {
                Text(if (ui.showSeamGuide) "隱藏接縫線" else "接縫安全線")
            }
        }

        Spacer(Modifier.height(8.dp))

        // Exposure compensation bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("EV:", color = R105Colors.TextMuted, fontSize = 12.sp)
            listOf(-1.0, -0.5, 0.0, 0.5, 1.0).forEach { ev ->
                FilterChip(
                    selected = kotlin.math.abs(ui.options.exposureCompensation - ev) < 0.05,
                    onClick = { controller.setExposureCompensation(ev) },
                    label = { Text(if (ev > 0) "+$ev" else "$ev", fontSize = 11.sp) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Bottom 40% One-hand Giant Ergonomic Action Area
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(86.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { controller.takePhoto() },
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                Text("📷 拍 360° 照片", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF061527))
            }

            Button(
                onClick = { controller.toggleVideoRecording() },
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (ui.state.isRecording) R105Colors.RecRed else R105Colors.Surface2,
                ),
                border = BorderStroke(2.dp, R105Colors.RecRed),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .height(12.dp)
                            .background(if (ui.state.isRecording) Color.White else R105Colors.RecRed, CircleShape),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (ui.state.isRecording) "停止錄影" else "開始錄影",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = R105Colors.Text,
                    )
                }
            }
        }
    }
}

@Composable
private fun DisconnectedPanel(
    ui: CompanionUiState,
    controller: CameraController,
    onPairClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("連線 LG 360 CAM (LG-R105)", color = R105Colors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    "1. 先拔除 USB 線，長按電源鍵 1 秒開機（綠燈亮）\n2. 像滑鼠雙擊一樣，0.5 秒內同時「喀喀」連按兩下電源＋快門（藍燈閃一下即開啟 Wi-Fi，不需持續閃爍）\n3. 專屬直連模式會自動保持 S25 Ultra 5G 行動網路不中斷",
                    color = R105Colors.TextMuted,
                    fontSize = 13.sp,
                )

                val derivedHint = remember(ui.ssid) { R105Protocol.computeDefaultPassword(ui.ssid) }
                OutlinedTextField(
                    value = ui.ssid,
                    onValueChange = { controller.updateWifiCredentials(it, ui.passphrase) },
                    label = { Text("相機 Wi-Fi 名稱 (如 LGR105_XXXXXX.OSC)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ui.passphrase,
                    onValueChange = { controller.updateWifiCredentials(ui.ssid, it) },
                    label = {
                        Text(
                            if (derivedHint.length == 8) "Wi-Fi 密碼（留空自動套用 $derivedHint）" else "Wi-Fi 密碼（留空自動套用 00 + 後六碼）",
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = onPairClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Text("🔍 系統彈窗搜尋並直連 R105（保留 5G）", fontWeight = FontWeight.Bold, color = Color(0xFF061527))
                }

                OutlinedButton(
                    onClick = { controller.connectViaWifiSpecifier() },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("依上方 SSID/密碼直連 R105", color = R105Colors.Text)
                }

                OutlinedButton(
                    onClick = { controller.connectManualActiveWifi() },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("我已手動切到相機 Wi-Fi → 偵測 192.168.43.1", color = R105Colors.TextMuted)
                }
            }
        }

        Surface(
            color = R105Colors.Surface2,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("無實機測試模式", color = R105Colors.Text, fontWeight = FontWeight.SemiBold)
                Text("內建完整 OSC Socket 伺服器與程序化 360° 全景圖，可直接驗證遙控、看門狗、OpenGL 球體檢視器與三星相簿存檔。", color = R105Colors.TextMuted, fontSize = 12.sp)
                Button(
                    onClick = { controller.connectMockCamera() },
                    colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Good),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("啟動 Mock R105 測試連線", color = Color(0xFF04220E), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
