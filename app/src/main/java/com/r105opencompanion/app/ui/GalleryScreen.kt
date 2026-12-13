package com.r105opencompanion.app.ui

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
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.r105opencompanion.app.link.CameraController
import com.r105opencompanion.app.link.CompanionUiState
import com.r105opencompanion.app.link.ConnectionStatus
import com.r105opencompanion.app.osc.FileKind

@Composable
fun GalleryScreen(ui: CompanionUiState, controller: CameraController) {
    Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("相機記憶卡相簿 (${ui.files.size})", color = R105Colors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            if (ui.status == ConnectionStatus.CONNECTED) {
                OutlinedButton(onClick = { controller.refreshFiles() }) {
                    Text("重新整理")
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (ui.status != ConnectionStatus.CONNECTED) {
            Text("請先連線至 LG-R105 或啟動 Mock 模式即可瀏覽相簿與 360° 全景。", color = R105Colors.TextMuted)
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
                        .clickable { controller.openPhotoInViewer(item) },
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val badge = if (item.kind == FileKind.PHOTO) "📷 360° 照片" else "🎬 雙魚眼影片"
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
                            }
                            TextButton(onClick = { controller.deleteCameraFile(item) }) {
                                Text("刪", color = R105Colors.RecRed)
                            }
                        }
                    }
                }
            }
        }
    }
}
