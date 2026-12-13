package com.r105opencompanion.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.media.MediaSyncState
import com.r105opencompanion.app.osc.FileKind

@Composable
fun StitchScreen(
    ui: CompanionUiState,
    controller: CameraController,
    onPickMediaFiles: () -> Unit,
) {
    val cal = ui.calibration
    val pendingVideos = ui.localMedia.count {
        it.kind == FileKind.VIDEO && (it.state == MediaSyncState.QUEUED || it.state == MediaSyncState.RAW_IMPORTED)
    }
    val activeItem = ui.localMedia.firstOrNull { it.state == MediaSyncState.STITCHING }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Hardware guard & Queue control card
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("手機端 OpenGL ES 3.0 縫合佇列", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val thermalText = if (ui.deviceThermalOk) "溫度正常" else "⚠️ 過熱保護暫停"
                val chargeText = if (ui.deviceCharging) "⚡ 充電中" else "未接電源"
                Text(
                    "剩餘空間 ${"%.1f".format(ui.freeSpaceGb)} GB · 電量 ${ui.deviceBatteryPct}% ($chargeText) · $thermalText",
                    color = R105Colors.TextMuted,
                    fontSize = 12.sp,
                )
                Text(
                    "待縫合影片：$pendingVideos 支（輸出 2560×1280 H.264 + Spatial Media V2 360° 標籤）",
                    color = R105Colors.Accent,
                    fontSize = 13.sp,
                )

                if (ui.stitchStatusText.isNotBlank() || activeItem != null) {
                    val prog = activeItem?.progress ?: 0f
                    LinearProgressIndicator(
                        progress = { prog.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        ui.stitchStatusText.ifBlank { "進度 ${(prog * 100).toInt()}%" },
                        color = R105Colors.TextMuted,
                        fontSize = 12.sp,
                    )
                }

                StitchSwitchRow(
                    title = "僅充電時縫合",
                    subtitle = "防止戶外沒帶行動電源時耗盡電量",
                    checked = ui.stitchOnlyWhenCharging,
                    onCheckedChange = { controller.setStitchOnlyWhenCharging(it) },
                )
                StitchSwitchRow(
                    title = "自動降混為 Stereo 立體聲 (AAC 48kHz)",
                    subtitle = "開啟後可直接上傳 IG/YT；關閉則嘗試保留原始音軌",
                    checked = ui.stitchDownmixStereo,
                    onCheckedChange = { controller.setStitchDownmixStereo(it) },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    if (ui.stitchQueueRunning) {
                        Button(
                            onClick = { controller.pauseStitchQueue() },
                            colors = ButtonDefaults.buttonColors(containerColor = R105Colors.RecRed),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("■ 安全暫停佇列", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = { controller.startStitchQueue() },
                            colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Good),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("▶ 開始 GPU 縫合佇列", color = Color(0xFF04220E), fontWeight = FontWeight.Bold)
                        }
                    }
                    OutlinedButton(onClick = onPickMediaFiles) {
                        Text("+ 匯入影片")
                    }
                }
            }
        }

        // 2. Per-Camera Calibration & 200% Seam Zoom Preview card
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("雙鏡頭校正 (${cal.ssidKey})", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { controller.resetCalibration() }) {
                        Text("重設預設 192°")
                    }
                }

                ui.seamPreviewBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "200% 接縫放大預覽",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp),
                    )
                }

                OutlinedButton(
                    onClick = { controller.generateSeamPreview() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("🔍 生成 200% 接縫放大預覽")
                }

                SliderRow("單鏡 FOV：${"%.1f°".format(cal.fovDeg)}", cal.fovDeg, 180f..210f) { v ->
                    controller.updateCalibration { it.copy(fovDeg = v) }
                }
                SliderRow("接縫融合寬度：${"%.1f°".format(cal.blendWidthDeg)}", cal.blendWidthDeg, 2f..30f) { v ->
                    controller.updateCalibration { it.copy(blendWidthDeg = v) }
                }
                SliderRow("水平校正 (Roll)：${"%.1f°".format(cal.rollDeg)}", cal.rollDeg, -15f..15f) { v ->
                    controller.updateCalibration { it.copy(rollDeg = v) }
                }
                SliderRow("前鏡頭半徑：${"%.3f".format(cal.frontRadius)}", cal.frontRadius, 0.46f..0.55f) { v ->
                    controller.updateCalibration { it.copy(frontRadius = v) }
                }
                SliderRow("後鏡頭半徑：${"%.3f".format(cal.backRadius)}", cal.backRadius, 0.46f..0.55f) { v ->
                    controller.updateCalibration { it.copy(backRadius = v) }
                }
                StitchSwitchRow(
                    title = "接縫亮度補償 (Seam Exposure Blend)",
                    subtitle = "自動平衡前後兩顆鏡頭逆光/順光亮度差",
                    checked = cal.seamExposureBlend,
                    onCheckedChange = { on -> controller.updateCalibration { it.copy(seamExposureBlend = on) } },
                )
            }
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Text(label, color = R105Colors.TextMuted, fontSize = 12.sp)
        Slider(value = value.coerceIn(range.start, range.endInclusive), valueRange = range, onValueChange = onChange)
    }
}

@Composable
private fun StitchSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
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
