package com.r105opencompanion.app.media

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.link.StitchQueueService
import com.r105opencompanion.app.media.reframe.EasingMode
import com.r105opencompanion.app.media.reframe.ReframeAspect
import com.r105opencompanion.app.media.reframe.ReframeKeyframe
import com.r105opencompanion.app.media.reframe.VideoReframer
import com.r105opencompanion.app.media.stitch.CalibrationProfile
import com.r105opencompanion.app.media.stitch.CalibrationStore
import com.r105opencompanion.app.media.stitch.DualFisheyeShader
import com.r105opencompanion.app.media.stitch.DualFisheyeVideoStitcher
import com.r105opencompanion.app.osc.FileKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Coordinates local/OTG SAF media indexing, per-camera GPU calibration,
 * background foreground-service video stitching, and Quaternion SLERP reframing.
 */
class MediaPipelineManager(
    private val appContext: Context,
    private val scope: CoroutineScope,
) {
    val calibrationStore = CalibrationStore(appContext)
    val indexStore = MediaIndexStore(appContext)

    private var stitchJob: Job? = null
    private var reframeJob: Job? = null

    data class DeviceHealth(
        val batteryPct: Int,
        val isCharging: Boolean,
        val thermalOk: Boolean,
        val freeSpaceGb: Double,
    )

    fun readDeviceHealth(): DeviceHealth {
        val batIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = (batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val pct = (level * 100) / scale
        val plugged = batIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val charging = plugged != 0
        val pm = appContext.getSystemService(PowerManager::class.java)
        val thermalOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            pm.currentThermalStatus < PowerManager.THERMAL_STATUS_SEVERE
        } else {
            true
        }
        val freeGb = SafMediaScanner.availableDataBytes(appContext) / (1024.0 * 1024.0 * 1024.0)
        return DeviceHealth(pct, charging, thermalOk, freeGb)
    }

    fun checkStitchAbortReason(onlyWhenCharging: Boolean): String? {
        val health = readDeviceHealth()
        if (onlyWhenCharging && !health.isCharging && health.batteryPct < 95) {
            return "僅充電時縫合已啟用（目前未接充電器，電量 ${health.batteryPct}%）"
        }
        if (health.batteryPct < 20 && !health.isCharging) {
            return "手機電量低於 20%，已安全暫停 GPU 縫合"
        }
        if (!health.thermalOk) {
            return "手機溫度過高（Thermal Throttling），已安全暫停保護硬體"
        }
        return null
    }

    fun scanSafTree(treeUri: Uri): List<LocalMediaItem> {
        SafMediaScanner.persistTreePermission(appContext, treeUri)
        indexStore.savedTreeUri = treeUri.toString()
        val scanned = SafMediaScanner.scanTree(appContext, treeUri, indexStore)
        indexStore.saveSnapshot(scanned)
        EventLog.log("SAF 掃描完成：找到 ${scanned.size} 筆雙魚眼影音")
        return scanned
    }

    fun addImportedUris(existing: List<LocalMediaItem>, uris: List<Uri>): List<LocalMediaItem> {
        val merged = existing.toMutableList()
        for (uri in uris) {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val item = SafMediaScanner.buildItemFromUri(appContext, uri, indexStore) ?: continue
            val idx = merged.indexOfFirst { it.id == item.id || (it.name == item.name && it.sizeBytes == item.sizeBytes) }
            if (idx >= 0) merged[idx] = item else merged.add(0, item)
        }
        indexStore.saveSnapshot(merged)
        return merged
    }

    fun registerLocalFile(existing: List<LocalMediaItem>, file: File, kind: FileKind): List<LocalMediaItem> {
        val item = LocalMediaItem(
            id = Uri.fromFile(file).toString(),
            name = file.name,
            uriString = Uri.fromFile(file).toString(),
            sizeBytes = file.length(),
            mtimeMs = file.lastModified(),
            kind = kind,
            state = MediaSyncState.RAW_IMPORTED,
        )
        val merged = existing.filterNot { it.id == item.id }.toMutableList()
        merged.add(0, item)
        indexStore.saveSnapshot(merged)
        return merged
    }

    fun discoverStitchedR105Videos(): List<Pair<Uri, String>> {
        val out = mutableListOf<Pair<Uri, String>>()
        val proj = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
        val sel = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%R105_360%")
        runCatching {
            appContext.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                proj,
                sel,
                args,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idCol))
                    out.add(uri to cursor.getString(nameCol))
                }
            }
        }
        return out
    }

    suspend fun renderSeamPreview(sourceUri: Uri, profile: CalibrationProfile): Bitmap = withContext(Dispatchers.IO) {
        val frame = DualFisheyeVideoStitcher.extractFirstFrameBitmap(appContext, sourceUri)
            ?: error("無法從選擇的影片擷取畫面進行 200% 接縫預覽")
        try {
            DualFisheyeShader.renderSeamPreview(frame, profile)
        } finally {
            frame.recycle()
        }
    }

    fun startStitchQueue(
        itemsProvider: () -> List<LocalMediaItem>,
        profile: CalibrationProfile,
        onlyWhenCharging: Boolean,
        downmixToStereo: Boolean,
        iso6709Location: String?,
        onItemsUpdated: (List<LocalMediaItem>) -> Unit,
        onStatus: (running: Boolean, text: String, banner: String?, error: String?) -> Unit,
        onStitchedPublished: (Uri, String) -> Unit,
    ) {
        if (stitchJob?.isActive == true) return
        val abortNow = checkStitchAbortReason(onlyWhenCharging)
        if (abortNow != null) {
            onStatus(false, abortNow, null, abortNow)
            return
        }
        stitchJob = scope.launch(Dispatchers.IO) {
            onStatus(true, "啟動 GPU 縫合佇列…", null, null)
            try {
                while (isActive) {
                    val current = itemsProvider()
                    val nextIdx = current.indexOfFirst {
                        it.kind == FileKind.VIDEO && (it.state == MediaSyncState.QUEUED || it.state == MediaSyncState.RAW_IMPORTED)
                    }
                    if (nextIdx < 0) {
                        onStatus(false, "佇列全數完成", "✅ GPU 360° 縫合佇列已全數完成", null)
                        break
                    }
                    val target = current[nextIdx]
                    val updateItem: (LocalMediaItem) -> Unit = { updated ->
                        val nextList = itemsProvider().toMutableList()
                        val idx = nextList.indexOfFirst { it.id == target.id }
                        if (idx >= 0) nextList[idx] = updated
                        indexStore.saveSnapshot(nextList)
                        onItemsUpdated(nextList)
                    }

                    indexStore.setState(target.fingerprint, MediaSyncState.STITCHING)
                    updateItem(target.copy(state = MediaSyncState.STITCHING, progress = 0f, errorText = null))
                    StitchQueueService.update(appContext, "正在 GPU 縫合 ${target.name}", "初始化管線…", 0)

                    try {
                        val res = DualFisheyeVideoStitcher.stitch(
                            context = appContext,
                            sourceUri = Uri.parse(target.uriString),
                            sourceName = target.name,
                            sourceSizeBytes = target.sizeBytes,
                            profile = profile,
                            downmixToStereo = downmixToStereo,
                            iso6709Location = iso6709Location,
                            onProgress = { frac, spd ->
                                val pct = (frac * 100f).toInt().coerceIn(0, 100)
                                updateItem(target.copy(state = MediaSyncState.STITCHING, progress = frac, speedRatio = spd))
                                val text = "縫合 ${target.name}：$pct% (${"%.1f".format(spd)}x)"
                                StitchQueueService.update(appContext, "R105 GPU 360° 縫合中", text, pct)
                                onStatus(true, text, null, null)
                            },
                            checkAbortReason = { checkStitchAbortReason(onlyWhenCharging) },
                        )
                        indexStore.setState(target.fingerprint, MediaSyncState.STITCHED_360, res.publishedUri.toString())
                        updateItem(
                            target.copy(
                                state = MediaSyncState.STITCHED_360,
                                progress = 1f,
                                stitchedUri = res.publishedUri.toString(),
                            )
                        )
                        onStitchedPublished(res.publishedUri, res.outputName)
                    } catch (e: Exception) {
                        EventLog.log("縫合失敗 (${target.name}): ${e.message}")
                        indexStore.setState(target.fingerprint, MediaSyncState.RAW_IMPORTED)
                        updateItem(target.copy(state = MediaSyncState.RAW_IMPORTED, progress = 0f, errorText = e.message))
                        onStatus(false, "已暫停：${e.message}", null, e.message)
                        break
                    }
                }
            } finally {
                StitchQueueService.stop(appContext)
            }
        }
    }

    fun pauseStitchQueue(onPaused: () -> Unit) {
        stitchJob?.cancel()
        stitchJob = null
        StitchQueueService.stop(appContext)
        onPaused()
    }

    fun exportReframe(
        sourceUri: Uri,
        sourceName: String,
        aspect: ReframeAspect,
        keyframes: List<ReframeKeyframe>,
        easing: EasingMode,
        onProgress: (Float) -> Unit,
        onDone: (Uri, String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (reframeJob?.isActive == true) return
        reframeJob = scope.launch(Dispatchers.IO) {
            StitchQueueService.update(appContext, "R105 Reframe 匯出中", "轉換 ${aspect.label}…", 0)
            try {
                val res = VideoReframer.export(
                    context = appContext,
                    sourceUri = sourceUri,
                    sourceName = sourceName,
                    aspect = aspect,
                    keyframes = keyframes,
                    easing = easing,
                    onProgress = { frac, _ ->
                        onProgress(frac)
                        StitchQueueService.update(
                            appContext,
                            "R105 Reframe 匯出中",
                            "$sourceName -> ${(frac * 100).toInt()}%",
                            (frac * 100).toInt().coerceIn(0, 100),
                        )
                    },
                    checkAbortReason = { checkStitchAbortReason(onlyWhenCharging = false) },
                )
                onDone(res.publishedUri, res.outputName)
            } catch (e: Exception) {
                EventLog.log("Reframe 匯出失敗: ${e.message}")
                onError(e.message ?: "Reframe failed")
            } finally {
                StitchQueueService.stop(appContext)
            }
        }
    }
}
