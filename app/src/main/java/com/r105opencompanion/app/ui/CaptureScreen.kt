package com.r105opencompanion.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.link.ConnectionStatus
import com.r105opencompanion.app.osc.R105Protocol
import com.r105opencompanion.app.viewer.LiveViewGlSurface
import com.r105opencompanion.app.viewer.LiveViewProjection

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

    var showManualExposure by remember { mutableStateOf(false) }
    var selectedProj by remember { mutableStateOf(LiveViewProjection.SPHERE_360) }

    DisposableEffect(Unit) {
        onDispose {
            controller.stopUdpLiveView()
            controller.stopLivePreview()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Top half: Live View (UDP 1234 interactive 360° GL OR HTTP MJPEG fallback OR Standby)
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
                if (ui.isUdpLiveActive && ui.useUdpLiveView && !ui.isMockMode && !ui.state.isRecording) {
                    AndroidView(
                        factory = { ctx ->
                            LiveViewGlSurface(
                                context = ctx,
                                onSurfaceReady = { surface -> controller.startUdpLiveView(surface) },
                                onSurfaceDestroyed = { controller.stopUdpLiveView() },
                            )
                        },
                        update = { view ->
                            view.calibration = ui.calibration
                            view.liveProjection = selectedProj
                            view.showSeamGuide = ui.showSeamGuide
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Floating projection selector pills
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LiveViewProjection.entries.forEach { mode ->
                            FilterChip(
                                selected = selectedProj == mode,
                                onClick = { selectedProj = mode },
                                label = { Text(mode.label, fontSize = 11.sp) },
                            )
                        }
                    }
                } else if (ui.isLivePreviewActive && frame != null) {
                    val bmp = remember(frame) { BitmapFactory.decodeByteArray(frame, 0, frame.size) }
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "即時雙魚眼預覽",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text("正在解碼即時影像…", color = R105Colors.TextMuted, fontSize = 13.sp)
                    }
                } else if (ui.isLivePreviewActive) {
                    Text("正在連線相機取得即時畫面…", color = R105Colors.Accent, fontSize = 14.sp)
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
                        val sdText = if (ui.options.remainingVideoMinutes >= 0) {
                            " · SD 卡剩餘約 ${ui.options.remainingVideoMinutes} 分鐘"
                        } else {
                            ""
                        }
                        Text(
                            text = if (ui.state.isRecording) {
                                "已錄製 ${ui.state.recordedTimeSec} 秒 · 看門狗於 ${ui.watchdogLimitSec / 60}m${ui.watchdogLimitSec % 60}s 安全分段$sdText"
                            } else {
                                "鏡頭：${if (ui.options.is360Mode) "360° 全景雙鏡" else "180° 廣角單鏡"}$sdText\n可點擊下方「即時預覽」啟動 15fps 拖曳取景或「脫機盲錄」。"
                            },
                            color = R105Colors.TextMuted,
                            fontSize = 13.sp,
                        )
                    }
                }

                if (ui.showSeamGuide && !ui.isUdpLiveActive) {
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

        Spacer(Modifier.height(8.dp))

        // Quick Mode & Preview Strip (360/180 lens toggle + Live View + Seam Guide + Manual Exposure)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = ui.options.is360Mode,
                onClick = { controller.toggleLensMode() },
                label = { Text(if (ui.options.is360Mode) "360° 雙鏡" else "180° 單鏡", fontSize = 12.sp) },
            )
            OutlinedButton(
                onClick = { controller.requestLivePreviewToggle() },
            ) {
                val active = ui.isUdpLiveActive || ui.isLivePreviewActive
                Text(if (active) "關閉預覽" else "即時預覽", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { controller.setShowSeamGuide(!ui.showSeamGuide) }) {
                Text(if (ui.showSeamGuide) "隱藏接縫" else "接縫線", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { showManualExposure = !showManualExposure }) {
                Text(if (showManualExposure) "收起手動" else "手動曝光", fontSize = 12.sp)
            }
        }

        if (showManualExposure) {
            ManualExposureDrawer(ui = ui, controller = controller)
        } else {
            // Compact EV bar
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
        }

        Spacer(Modifier.height(6.dp))

        // Bottom One-hand Giant Ergonomic Action Area + Fire-and-Forget button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { controller.takePhoto() },
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Accent),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
            ) {
                Text("📷 拍 360° 照", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFF061527))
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
                            .width(11.dp)
                            .height(11.dp)
                            .background(if (ui.state.isRecording) Color.White else R105Colors.RecRed, CircleShape),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (ui.state.isRecording) "停止錄影" else "開始錄影",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = R105Colors.Text,
                    )
                }
            }
        }

        val justRecorded = ui.lastRecordedCameraFile
        if (!ui.state.isRecording && justRecorded != null) {
            Button(
                onClick = { controller.openCameraVideoWithAutoStitch(justRecorded) },
                colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Good),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("▶ 一鍵下載＋自動縫合觀看剛錄的 ${justRecorded.name}", color = Color(0xFF04220E), fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }
        if (!ui.state.isRecording) {
            TextButton(
                onClick = { controller.startOfflineLongRecord() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("🔥 啟動「脫機盲錄」（開錄後可關閉 Wi-Fi 省電長錄，拍完再重連停止）", color = R105Colors.Warn, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ManualExposureDrawer(ui: CompanionUiState, controller: CameraController) {
    var iso by remember(ui.options.lgIso) { mutableIntStateOf(ui.options.lgIso) }
    var shutter by remember(ui.options.lgShutterSpeed) { mutableStateOf(ui.options.lgShutterSpeed) }
    var wb by remember(ui.options.whiteBalance) { mutableStateOf(ui.options.whiteBalance) }
    var ev by remember(ui.options.exposureCompensation) { mutableDoubleStateOf(ui.options.exposureCompensation) }

    Surface(
        color = R105Colors.Surface2,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("ISO:", color = R105Colors.TextMuted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                listOf(0 to "Auto", 100 to "100", 200 to "200", 400 to "400", 800 to "800").forEach { (v, lbl) ->
                    FilterChip(selected = iso == v, onClick = { iso = v }, label = { Text(lbl, fontSize = 11.sp) })
                }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("快門:", color = R105Colors.TextMuted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                listOf("0" to "Auto", "1/125" to "1/125", "1/500" to "1/500", "1/1000" to "1/1000").forEach { (v, lbl) ->
                    FilterChip(selected = shutter == v, onClick = { shutter = v }, label = { Text(lbl, fontSize = 11.sp) })
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("auto" to "自動白平衡", "daylight" to "日光", "cloudy-daylight" to "陰天").forEach { (v, lbl) ->
                        FilterChip(selected = wb == v, onClick = { wb = v }, label = { Text(lbl, fontSize = 11.sp) })
                    }
                }
                Button(onClick = { controller.setManualExposure(iso, shutter, wb, ev) }) {
                    Text("套用", fontSize = 12.sp)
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
