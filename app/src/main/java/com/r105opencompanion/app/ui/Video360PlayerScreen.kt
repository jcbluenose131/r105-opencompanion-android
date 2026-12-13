package com.r105opencompanion.app.ui

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.r105opencompanion.app.viewer.Projection
import com.r105opencompanion.app.viewer.Video360GlSurface
import kotlinx.coroutines.delay

@Composable
fun Video360PlayerScreen(
    videoUriString: String,
    videoName: String,
    onBack: () -> Unit,
    onGoToReframe: () -> Unit,
) {
    val context = LocalContext.current
    var projection by remember { mutableStateOf(Projection.RECTILINEAR) }
    var glViewRef by remember { mutableStateOf<Video360GlSurface?>(null) }
    var playerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableIntStateOf(1) }
    var positionMs by remember { mutableIntStateOf(0) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(playerRef, isPlaying) {
        while (true) {
            val mp = playerRef
            if (mp != null) {
                runCatching {
                    if (mp.isPlaying) {
                        positionMs = mp.currentPosition
                        isPlaying = true
                    }
                }
            }
            delay(200L)
        }
    }

    DisposableEffect(videoUriString) {
        onDispose {
            runCatching {
                playerRef?.stop()
                playerRef?.release()
            }
            playerRef = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        AndroidView(
            factory = { ctx ->
                Video360GlSurface(
                    context = ctx,
                    onSurfaceReady = { surface ->
                        runCatching {
                            playerRef?.release()
                            val mp = MediaPlayer().apply {
                                setDataSource(ctx, Uri.parse(videoUriString))
                                setSurface(surface)
                                isLooping = true
                                setOnPreparedListener { readyMp ->
                                    durationMs = readyMp.duration.coerceAtLeast(1)
                                    readyMp.start()
                                    isPlaying = true
                                }
                                setOnErrorListener { _, what, extra ->
                                    errorMsg = "影片播放錯誤 ($what / $extra)"
                                    isPlaying = false
                                    true
                                }
                                prepareAsync()
                            }
                            playerRef = mp
                        }.onFailure { e ->
                            errorMsg = "無法載入 360° 影片：${e.message}"
                        }
                    },
                    onSurfaceDestroyed = {
                        runCatching { playerRef?.setSurface(null) }
                    },
                ).also { glViewRef = it }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Top HUD bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Color(0x99000000))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(videoName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("拖曳環顧 · 雙指縮放 · 雙擊回正", color = R105Colors.TextMuted, fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = {
                    val next = if (projection == Projection.RECTILINEAR) Projection.STEREOGRAPHIC else Projection.RECTILINEAR
                    projection = next
                    glViewRef?.setProjection(next)
                },
            ) {
                Text(if (projection == Projection.RECTILINEAR) "360° 視角" else "小行星", color = R105Colors.Accent, fontSize = 12.sp)
            }
        }

        if (errorMsg != null) {
            Surface(
                color = Color(0xCC3A1618),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            ) {
                Text(errorMsg!!, color = Color.White, modifier = Modifier.padding(16.dp))
            }
        }

        // Bottom HUD controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xB3090B0E))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        val mp = playerRef ?: return@IconButton
                        runCatching {
                            if (mp.isPlaying) {
                                mp.pause()
                                isPlaying = false
                            } else {
                                mp.start()
                                isPlaying = true
                            }
                        }
                    },
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "暫停" else "播放",
                        tint = Color.White,
                    )
                }
                Slider(
                    value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                    valueRange = 0f..durationMs.toFloat(),
                    onValueChange = { target ->
                        positionMs = target.toInt()
                        runCatching { playerRef?.seekTo(positionMs) }
                    },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${formatMmSs(positionMs)} / ${formatMmSs(durationMs)}",
                    color = R105Colors.TextMuted,
                    fontSize = 11.sp,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onGoToReframe,
                    colors = ButtonDefaults.buttonColors(containerColor = R105Colors.Accent),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("✂️ 去剪輯 (Reframe)", color = Color(0xFF061527), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(Uri.parse(videoUriString), "video/mp4")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(intent)
                        }.onFailure {
                            Toast.makeText(context, "系統相簿無法開啟：${it.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("📱 系統相簿播放", color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun formatMmSs(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%02d:%02d".format(min, sec)
}
