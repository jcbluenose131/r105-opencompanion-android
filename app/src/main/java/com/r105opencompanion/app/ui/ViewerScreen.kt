package com.r105opencompanion.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.r105opencompanion.app.osc.CameraFile
import com.r105opencompanion.app.viewer.PanoramaView
import com.r105opencompanion.app.viewer.Projection

@Composable
fun ViewerScreen(
    file: CameraFile,
    jpegBytes: ByteArray,
    onBack: () -> Unit,
    onSaveToGallery: () -> Unit,
) {
    val context = LocalContext.current
    var projection by remember { mutableStateOf(Projection.RECTILINEAR) }
    val bitmap = remember(jpegBytes) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 4096) sample *= 2
        BitmapFactory.decodeByteArray(
            jpegBytes,
            0,
            jpegBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    }
    val panoView = remember { PanoramaView(context) }

    DisposableEffect(bitmap) {
        panoView.showBitmap(bitmap)
        onDispose {
            panoView.showBitmap(null)
            bitmap?.recycle()
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(R105Colors.Bg)) {
        Surface(color = R105Colors.Surface, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OutlinedButton(onClick = onBack) { Text("← 返回") }
                Text(file.name, color = R105Colors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Button(
                    onClick = onSaveToGallery,
                    colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Good),
                ) {
                    Text("存三星相簿", color = Color(0xFF04220E), fontWeight = FontWeight.Bold)
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { panoView },
                modifier = Modifier.fillMaxSize(),
            )
            Surface(
                color = Color(0xAA090B0E),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = {
                        val next = if (projection == Projection.RECTILINEAR) Projection.STEREOGRAPHIC else Projection.RECTILINEAR
                        projection = next
                        panoView.setProjection(next)
                    }) {
                        Text(if (projection == Projection.RECTILINEAR) "切換小行星" else "切換標準 360°")
                    }
                    Spacer(Modifier.width(4.dp))
                    OutlinedButton(onClick = { panoView.resetView() }) {
                        Text("重置視角")
                    }
                }
            }
        }
    }
}
