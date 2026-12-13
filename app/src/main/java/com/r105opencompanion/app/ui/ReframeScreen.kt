package com.r105opencompanion.app.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.media.reframe.EasingMode
import com.r105opencompanion.app.media.reframe.ReframeAspect
import com.r105opencompanion.app.media.reframe.ReframeKeyframe
import kotlin.math.roundToInt

@Composable
fun ReframeScreen(
    ui: CompanionUiState,
    controller: CameraController,
    onPick360Video: () -> Unit,
) {
    var timeSec by remember { mutableFloatStateOf(0f) }
    var yawDeg by remember { mutableFloatStateOf(0f) }
    var pitchDeg by remember { mutableFloatStateOf(0f) }
    var rollDeg by remember { mutableFloatStateOf(0f) }
    var fovDeg by remember { mutableFloatStateOf(90f) }
    var littlePlanet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Source Picker Card
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("平面裁切（轉一般直式／橫式影片）", color = R105Colors.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "從 360° 影片挑角度，輸出 IG Reels／YouTube／LINE 可直接看的一般影片",
                    color = R105Colors.TextMuted,
                    fontSize = 12.sp,
                )
                Text(
                    if (ui.reframeSourceName.isBlank()) "尚未選擇已縫合 360° MP4" else "目前來源：${ui.reframeSourceName}",
                    color = if (ui.reframeSourceName.isBlank()) R105Colors.TextMuted else R105Colors.Accent,
                    fontSize = 13.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPick360Video, modifier = Modifier.weight(1f)) {
                        Text("📂 挑選 360° 影片")
                    }
                    OutlinedButton(onClick = { controller.refreshStitchedVideos() }) {
                        Text("🔄 掃描相簿")
                    }
                }
                if (ui.availableStitchedVideos.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ui.availableStitchedVideos.take(6).forEach { (uriStr, name) ->
                            FilterChip(
                                selected = ui.reframeSourceUri == uriStr,
                                onClick = { controller.setReframeSource(Uri.parse(uriStr), name) },
                                label = { Text(name, fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }
        }

        // 2. Output Aspect & Easing Card
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("輸出比例與運鏡曲線", color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReframeAspect.entries.forEach { aspect ->
                        FilterChip(
                            selected = ui.reframeAspect == aspect,
                            onClick = { controller.setReframeAspect(aspect) },
                            label = { Text(aspect.label, fontSize = 12.sp) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EasingMode.entries.forEach { mode ->
                        FilterChip(
                            selected = ui.reframeEasing == mode,
                            onClick = { controller.setReframeEasing(mode) },
                            label = { Text(mode.label, fontSize = 12.sp) },
                        )
                    }
                }
            }
        }

        // 3. Keyframe Editor Card
        Surface(
            color = R105Colors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, R105Colors.Line),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("新增／微調關鍵影格", color = R105Colors.Text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text("時間點：${"%.1f".format(timeSec)} 秒", color = R105Colors.TextMuted, fontSize = 12.sp)
                Slider(value = timeSec, valueRange = 0f..60f, onValueChange = { timeSec = (it * 2f).roundToInt() / 2f })

                Text("水平旋轉 (Yaw)：${yawDeg.roundToInt()}°", color = R105Colors.TextMuted, fontSize = 12.sp)
                Slider(value = yawDeg, valueRange = -180f..180f, onValueChange = { yawDeg = it })

                Text("俯仰角 (Pitch)：${pitchDeg.roundToInt()}°", color = R105Colors.TextMuted, fontSize = 12.sp)
                Slider(value = pitchDeg, valueRange = -89f..89f, onValueChange = { pitchDeg = it })

                Text("廣角視野 (FOV)：${fovDeg.roundToInt()}°", color = R105Colors.TextMuted, fontSize = 12.sp)
                Slider(value = fovDeg, valueRange = 45f..240f, onValueChange = { fovDeg = it })

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("小行星投影 (Little Planet)", color = R105Colors.Text, fontSize = 13.sp)
                    Switch(checked = littlePlanet, onCheckedChange = {
                        littlePlanet = it
                        if (it && fovDeg < 160f) fovDeg = 200f
                    })
                }

                OutlinedButton(
                    onClick = {
                        controller.addOrUpdateKeyframe(
                            ReframeKeyframe(
                                timeMs = (timeSec * 1000f).toLong(),
                                yawDeg = yawDeg,
                                pitchDeg = pitchDeg,
                                rollDeg = rollDeg,
                                fovDeg = fovDeg,
                                isLittlePlanet = littlePlanet,
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("+ 加入／覆蓋 ${"%.1f".format(timeSec)}s 關鍵影格")
                }

                Spacer(Modifier.height(6.dp))
                Text("已設定關鍵影格 (${ui.reframeKeyframes.size})", color = R105Colors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                ui.reframeKeyframes.forEach { kf ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val lpTag = if (kf.isLittlePlanet) " [小行星]" else ""
                        Text(
                            "${"%.1f".format(kf.timeMs / 1000f)}s · Yaw ${kf.yawDeg.roundToInt()}° · Pitch ${kf.pitchDeg.roundToInt()}° · FOV ${kf.fovDeg.roundToInt()}°$lpTag",
                            color = R105Colors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (ui.reframeKeyframes.size > 1) {
                            TextButton(onClick = { controller.removeKeyframe(kf.timeMs) }) {
                                Text("刪", color = R105Colors.RecRed)
                            }
                        }
                    }
                }
            }
        }

        // 4. Export CTA
        if (ui.reframeExporting) {
            LinearProgressIndicator(progress = { ui.reframeProgress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("匯出進度 ${(ui.reframeProgress * 100).toInt()}%…", color = R105Colors.Accent, fontSize = 12.sp)
        }
        Button(
            onClick = { controller.exportReframeVideo() },
            enabled = !ui.reframeExporting && ui.reframeSourceUri != null,
            colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(
                if (ui.reframeExporting) "正在 GPU 渲染平面影片…" else "🎬 匯出一般平面影片 (立體聲 48kHz AAC)",
                color = Color(0xFF061527),
                fontWeight = FontWeight.Bold,
            )
        }
        if (ui.lastReframeName.isNotBlank()) {
            Text("✅ 最新輸出：Movies/R105_Reframe/${ui.lastReframeName}", color = R105Colors.Good, fontSize = 12.sp)
        }
    }
}
