package com.r105opencompanion.app.link

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.Network
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.media.Jpeg360
import com.r105opencompanion.app.media.MediaSaver
import com.r105opencompanion.app.osc.CameraFile
import com.r105opencompanion.app.osc.CameraInfo
import com.r105opencompanion.app.osc.CameraOptionsSnapshot
import com.r105opencompanion.app.osc.CameraState
import com.r105opencompanion.app.osc.FileKind
import com.r105opencompanion.app.osc.MockR105Server
import com.r105opencompanion.app.osc.R105OscClient
import com.r105opencompanion.app.osc.R105Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class ConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class CompanionUiState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val isMockMode: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val bssid: String? = null,
    val host: String = R105Protocol.DEFAULT_HOST,
    val port: Int = R105Protocol.DEFAULT_PORT,
    val info: CameraInfo = CameraInfo(),
    val state: CameraState = CameraState(),
    val options: CameraOptionsSnapshot = CameraOptionsSnapshot(),
    val files: List<CameraFile> = emptyList(),
    val previewFrame: ByteArray? = null,
    val isLivePreviewActive: Boolean = false,
    val showSeamGuide: Boolean = false,
    val watchdogEnabled: Boolean = true,
    val watchdogLimitSec: Int = R105Protocol.DEFAULT_WATCHDOG_SEC,
    val watchdogRotations: Int = 0,
    val attachPhoneGps: Boolean = true,
    val volumeShutterEnabled: Boolean = true,
    val isBusy: Boolean = false,
    val busyText: String = "",
    val lastSavedUri: String? = null,
    val viewerPhotoBytes: ByteArray? = null,
    val viewerPhotoFile: CameraFile? = null,
    val bannerMessage: String? = null,
    val lastError: String? = null,
)

class CameraController(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = appContext.getSharedPreferences("r105_settings", Context.MODE_PRIVATE)
    private val cameraNetwork = CameraNetwork(appContext)

    private var client: R105OscClient? = null
    private var mockServer: MockR105Server? = null
    private var sessionId: String? = null
    private var pollJob: Job? = null
    private var previewJob: Job? = null
    private var watchdogBusy = false

    private val _ui = MutableStateFlow(
        CompanionUiState(
            ssid = prefs.getString(PREF_SSID, "").orEmpty(),
            passphrase = prefs.getString(PREF_PASS, "").orEmpty(),
            watchdogEnabled = prefs.getBoolean(PREF_WATCHDOG_EN, true),
            watchdogLimitSec = prefs.getInt(PREF_WATCHDOG_SEC, R105Protocol.DEFAULT_WATCHDOG_SEC),
            attachPhoneGps = prefs.getBoolean(PREF_GPS, true),
            volumeShutterEnabled = prefs.getBoolean(PREF_VOL_SHUTTER, true),
            showSeamGuide = prefs.getBoolean(PREF_SEAM_GUIDE, false),
        )
    )
    val ui: StateFlow<CompanionUiState> = _ui.asStateFlow()

    fun updateWifiCredentials(ssid: String, passphrase: String) {
        prefs.edit().putString(PREF_SSID, ssid).putString(PREF_PASS, passphrase).apply()
        _ui.update { it.copy(ssid = ssid, passphrase = passphrase) }
    }

    fun setWatchdog(enabled: Boolean, limitSec: Int = _ui.value.watchdogLimitSec) {
        val clamped = limitSec.coerceIn(60, 1200)
        prefs.edit().putBoolean(PREF_WATCHDOG_EN, enabled).putInt(PREF_WATCHDOG_SEC, clamped).apply()
        _ui.update { it.copy(watchdogEnabled = enabled, watchdogLimitSec = clamped) }
    }

    fun setAttachPhoneGps(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_GPS, enabled).apply()
        _ui.update { it.copy(attachPhoneGps = enabled) }
    }

    fun setVolumeShutter(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_VOL_SHUTTER, enabled).apply()
        _ui.update { it.copy(volumeShutterEnabled = enabled) }
    }

    fun setShowSeamGuide(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SEAM_GUIDE, enabled).apply()
        _ui.update { it.copy(showSeamGuide = enabled) }
    }

    fun clearBanner() {
        _ui.update { it.copy(bannerMessage = null, lastError = null) }
    }

    /** Connects directly to LG-R105 via Wi-Fi NetworkSpecifier (keeps S25 Ultra 5G active). */
    fun connectViaWifiSpecifier(ssidOverride: String? = null, bssidOverride: String? = null) {
        val cur = _ui.value
        val ssid = ssidOverride ?: cur.ssid
        val pass = cur.passphrase.ifBlank { R105Protocol.computeDefaultPassword(ssid) }
        if (pass.isBlank() && ssid.isNotBlank()) {
            _ui.update { it.copy(lastError = "請輸入相機 Wi-Fi 密碼（預設 00 + 後六碼）") }
            return
        }
        updateWifiCredentials(ssid, pass)
        _ui.update { it.copy(status = ConnectionStatus.CONNECTING, bssid = bssidOverride, lastError = null, bannerMessage = "正在請求專屬 Wi-Fi 連線（保持 5G 在線）…") }
        cameraNetwork.requestSoftAp(
            ssid = ssid.ifBlank { null },
            bssid = bssidOverride,
            passphrase = pass,
            listener = object : CameraNetwork.Listener {
                override fun onAvailable(network: Network, host: String) {
                    scope.launch { establishOscSession(host, R105Protocol.DEFAULT_PORT, network, mock = false) }
                }
                override fun onLost() {
                    scope.launch { handleLinkLost("相機 Wi-Fi 已中斷") }
                }
                override fun onUnavailable() {
                    scope.launch {
                        _ui.update {
                            it.copy(
                                status = ConnectionStatus.ERROR,
                                lastError = "找不到 LG-R105 熱點或授權已取消（請確認相機已開機且雙按電源+快門閃藍燈）",
                            )
                        }
                    }
                }
            },
        )
    }

    /** Fallback when the user manually joined LGR105_*.OSC in Android Settings. */
    fun connectManualActiveWifi() {
        _ui.update { it.copy(status = ConnectionStatus.CONNECTING, lastError = null, bannerMessage = "正在偵測目前 Wi-Fi 上的 192.168.43.1:6624…") }
        val wifiNet = cameraNetwork.findExistingWifiNetwork()
        scope.launch {
            establishOscSession(R105Protocol.DEFAULT_HOST, R105Protocol.DEFAULT_PORT, wifiNet, mock = false)
        }
    }

    /** Starts built-in loopback Mock R105 OSC Server for offline verification without hardware. */
    fun connectMockCamera() {
        disconnect()
        _ui.update { it.copy(status = ConnectionStatus.CONNECTING, lastError = null) }
        scope.launch(Dispatchers.IO) {
            val server = MockR105Server()
            val port = server.start()
            mockServer = server
            EventLog.log("Mock R105 OSC 伺服器啟動於 127.0.0.1:$port")
            scope.launch {
                establishOscSession("127.0.0.1", port, null, mock = true)
            }
        }
    }

    private suspend fun establishOscSession(host: String, port: Int, network: Network?, mock: Boolean) {
        val osc = R105OscClient(host = host, port = port, network = network)
        client = osc
        try {
            val info = osc.getInfo()
            val sid = runCatching { osc.startSession() }.getOrNull()
            sessionId = sid
            // Always synchronize camera RTC clock immediately upon connect
            val syncErr = runCatching { osc.syncDateTimeZone(sid) }.exceptionOrNull()
            if (syncErr != null) EventLog.log("RTC 時間同步略過: ${syncErr.message}") else EventLog.log("已自動同步手機精確時區至 R105")
            val opts = osc.getOptions(sid)
            val st = osc.getState()
            val files = runCatching { osc.listFiles() }.getOrElse {
                EventLog.log("讀取檔案清單失敗（未插卡或忙線）: ${it.message}")
                emptyList()
            }
            _ui.update {
                it.copy(
                    status = ConnectionStatus.CONNECTED,
                    isMockMode = mock,
                    host = host,
                    port = port,
                    info = info,
                    options = opts,
                    state = st,
                    files = files,
                    watchdogRotations = 0,
                    bannerMessage = if (mock) "Mock 模擬模式已連線（真實 OSC Socket + 360° 檢視器測試）" else "已連線至 ${info.model}（已同步時區）",
                    lastError = null,
                )
            }
            vibratePulse(short = true)
            updateNotification(info.model, st)
            startPollingLoop()
        } catch (e: Exception) {
            EventLog.log("OSC 連線失敗: ${e.message}")
            client = null
            mockServer?.close()
            mockServer = null
            _ui.update {
                it.copy(
                    status = ConnectionStatus.ERROR,
                    lastError = "無法連線至相機 OSC (${host}:$port)：${e.message}",
                )
            }
        }
    }

    fun disconnect() {
        pollJob?.cancel()
        pollJob = null
        stopLivePreview()
        val oldClient = client
        val oldSid = sessionId
        client = null
        sessionId = null
        if (oldClient != null && oldSid != null) {
            scope.launch { oldClient.closeSession(oldSid) }
        }
        mockServer?.close()
        mockServer = null
        cameraNetwork.release()
        CameraLinkService.stop(appContext)
        _ui.update {
            it.copy(
                status = ConnectionStatus.DISCONNECTED,
                isMockMode = false,
                isLivePreviewActive = false,
                previewFrame = null,
                bannerMessage = "已中斷相機連線",
            )
        }
    }

    private fun handleLinkLost(reason: String) {
        if (_ui.value.status == ConnectionStatus.DISCONNECTED) return
        pollJob?.cancel()
        pollJob = null
        stopLivePreview()
        CameraLinkService.stop(appContext)
        _ui.update {
            it.copy(
                status = ConnectionStatus.DISCONNECTED,
                isLivePreviewActive = false,
                lastError = reason,
            )
        }
    }

    private fun startPollingLoop() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var ticks = 0
            while (true) {
                delay(1500L)
                val osc = client ?: break
                val st = runCatching { osc.getState() }.getOrNull() ?: continue
                val cur = _ui.value
                _ui.update { it.copy(state = st) }
                if (ticks % 2 == 0) {
                    updateNotification(cur.info.model, st)
                }
                ticks++

                if (R105Protocol.shouldTriggerLowBatteryStop(st.isRecording, st.batteryLevel) && !watchdogBusy) {
                    watchdogBusy = true
                    EventLog.log("安全保護：電量過低 (${((st.batteryLevel ?: 0f) * 100).toInt()}%)，自動安全停錄！")
                    runCatching { osc.stopCapture(sessionId) }
                    vibratePulse(short = false)
                    _ui.update { it.copy(bannerMessage = "⚠️ 電量低於 7%，已自動安全停止錄影並封裝 MP4") }
                    refreshFiles()
                    watchdogBusy = false
                } else if (cur.watchdogEnabled &&
                    R105Protocol.shouldTriggerWatchdog(st.isRecording, st.recordedTimeSec, cur.watchdogLimitSec) &&
                    !watchdogBusy
                ) {
                    watchdogBusy = true
                    EventLog.log("20 分鐘防斷錄看門狗觸發（已錄 ${st.recordedTimeSec}s）：自動存檔重錄")
                    runCatching {
                        osc.stopCapture(sessionId)
                        delay(1500L)
                        osc.startCapture(sessionId)
                    }.onSuccess {
                        vibratePulse(short = false)
                        _ui.update { it.copy(watchdogRotations = it.watchdogRotations + 1, bannerMessage = "🔄 看門狗已無縫分段存檔並續錄") }
                    }.onFailure { e ->
                        EventLog.log("看門狗續錄異常: ${e.message}")
                    }
                    watchdogBusy = false
                }
            }
        }
    }

    fun takePhoto() {
        val osc = client ?: return
        scope.launch {
            _ui.update { it.copy(isBusy = true, busyText = "正在拍攝 16MP 360° 照片…", lastError = null) }
            try {
                stopLivePreview()
                ensureCaptureMode(osc, "image")
                val uri = osc.takePicture(sessionId)
                vibratePulse(short = true)
                EventLog.log("拍照完成: $uri")
                refreshFiles()
                _ui.update { it.copy(bannerMessage = "📷 拍攝完成${uri?.let { u -> "：${u.substringAfterLast('/')}" } ?: ""}") }
            } catch (e: Exception) {
                EventLog.log("拍照失敗: ${e.message}")
                _ui.update { it.copy(lastError = "拍照失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    fun toggleVideoRecording() {
        val osc = client ?: return
        val currentlyRec = _ui.value.state.isRecording
        scope.launch {
            _ui.update { it.copy(isBusy = true, busyText = if (currentlyRec) "正在安全停止並存檔…" else "正在切換錄影模式並啟動錄影…", lastError = null) }
            try {
                if (currentlyRec) {
                    val saved = osc.stopCapture(sessionId)
                    vibratePulse(short = false)
                    EventLog.log("停止錄影，已寫入 ${saved.size} 筆檔案")
                    val freshState = runCatching { osc.getState() }.getOrDefault(_ui.value.state.copy(captureStatus = "idle"))
                    _ui.update { it.copy(state = freshState, bannerMessage = "■ 錄影已停止並安全寫入 SD 卡") }
                    updateNotification(_ui.value.info.model, freshState)
                    refreshFiles()
                } else {
                    // Crucial safety: stop live preview AND switch LG-R105 captureMode to video first
                    stopLivePreview()
                    ensureCaptureMode(osc, "video")
                    osc.startCapture(sessionId)
                    vibratePulse(short = true)
                    EventLog.log("開始錄影（已切換至 video 模式並自動關閉即時預覽）")
                    val freshState = runCatching { osc.getState() }.getOrDefault(_ui.value.state.copy(captureStatus = "shooting"))
                    _ui.update { it.copy(state = freshState, bannerMessage = "● 錄影中（可安心鎖屏，手機不休眠）") }
                    updateNotification(_ui.value.info.model, freshState)
                }
            } catch (e: Exception) {
                EventLog.log("錄影控制失敗: ${e.message}")
                _ui.update { it.copy(lastError = "錄影指令失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    private suspend fun ensureCaptureMode(osc: R105OscClient, targetMode: String) {
        if (_ui.value.options.captureMode.equals(targetMode, ignoreCase = true)) return
        osc.setOptions(JSONObject().put("captureMode", targetMode), sessionId)
        delay(350L)
        val refreshed = runCatching { osc.getOptions(sessionId) }.getOrNull()
        if (refreshed != null) {
            _ui.update { it.copy(options = refreshed) }
        } else {
            _ui.update { it.copy(options = it.options.copy(captureMode = targetMode)) }
        }
    }

    fun toggleLivePreview(peekSeconds: Int = 0) {
        if (_ui.value.isLivePreviewActive) {
            stopLivePreview()
            return
        }
        val osc = client ?: return
        if (_ui.value.state.isRecording) {
            _ui.update { it.copy(bannerMessage = "錄影中已自動停用即時預覽以防 R105 過熱斷線") }
            return
        }
        previewJob?.cancel()
        _ui.update { it.copy(isLivePreviewActive = true) }
        previewJob = scope.launch {
            val endAt = if (peekSeconds > 0) System.currentTimeMillis() + peekSeconds * 1000L else Long.MAX_VALUE
            while (_ui.value.isLivePreviewActive && System.currentTimeMillis() < endAt) {
                val frame = runCatching { osc.getLivePreviewFrame() }.getOrNull()
                if (frame != null) {
                    _ui.update { it.copy(previewFrame = frame) }
                }
                delay(450L)
            }
            _ui.update { it.copy(isLivePreviewActive = false) }
        }
    }

    fun stopLivePreview() {
        previewJob?.cancel()
        previewJob = null
        _ui.update { it.copy(isLivePreviewActive = false) }
    }

    fun setExposureCompensation(ev: Double) {
        val osc = client ?: return
        scope.launch {
            runCatching { osc.setOptions(JSONObject().put("exposureCompensation", ev), sessionId) }
                .onSuccess {
                    val opts = osc.getOptions(sessionId)
                    _ui.update { it.copy(options = opts) }
                }
        }
    }

    fun setWhiteBalance(wb: String) {
        val osc = client ?: return
        scope.launch {
            runCatching { osc.setOptions(JSONObject().put("whiteBalance", wb), sessionId) }
                .onSuccess {
                    val opts = osc.getOptions(sessionId)
                    _ui.update { it.copy(options = opts) }
                }
        }
    }

    fun refreshFiles() {
        val osc = client ?: return
        scope.launch {
            runCatching { osc.listFiles() }
                .onSuccess { list -> _ui.update { it.copy(files = list) } }
                .onFailure { e -> _ui.update { it.copy(lastError = "讀取相機相簿失敗：${e.message}") } }
        }
    }

    fun openPhotoInViewer(file: CameraFile) {
        val osc = client ?: return
        if (file.kind != FileKind.PHOTO) {
            _ui.update { it.copy(bannerMessage = "影片 (${file.name}) 建議經電腦 USB 搭配 R105 Studio 進行 5.1 聲道 360° 縫合") }
            return
        }
        scope.launch {
            _ui.update { it.copy(isBusy = true, busyText = "正在下載 ${file.name}…") }
            try {
                val bytes = osc.getImage(file.fileUri)
                _ui.update { it.copy(viewerPhotoBytes = bytes, viewerPhotoFile = file) }
            } catch (e: Exception) {
                _ui.update { it.copy(lastError = "下載照片失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    fun closeViewer() {
        _ui.update { it.copy(viewerPhotoBytes = null, viewerPhotoFile = null) }
    }

    fun saveViewerPhotoToGallery() {
        val file = _ui.value.viewerPhotoFile ?: return
        val rawBytes = _ui.value.viewerPhotoBytes ?: return
        scope.launch(Dispatchers.IO) {
            _ui.update { it.copy(isBusy = true, busyText = "正在驗證 GPano 標籤並寫入三星相簿…") }
            try {
                var enriched = Jpeg360.ensureGpanoXmp(rawBytes, file.width, file.height)
                if (_ui.value.attachPhoneGps) {
                    val loc = readLastLocationOrNull()
                    enriched = Jpeg360.applyOptionalGps(appContext, enriched, loc)
                }
                val savedUri = MediaSaver.saveBytes(appContext, file.name, FileKind.PHOTO, enriched)
                EventLog.log("已存入手機相簿 Pictures/R105_360/${file.name} -> $savedUri")
                _ui.update {
                    it.copy(
                        lastSavedUri = savedUri.toString(),
                        bannerMessage = "✅ 已存至手機 Pictures/${MediaSaver.FOLDER}/${file.name}（含 GPano 360° 標籤）",
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(lastError = "寫入相簿失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    fun deleteCameraFile(file: CameraFile) {
        val osc = client ?: return
        scope.launch {
            runCatching { osc.deleteFile(file.fileUri) }
                .onSuccess {
                    EventLog.log("已從相機刪除 ${file.name}")
                    refreshFiles()
                    _ui.update { it.copy(bannerMessage = "已刪除相機內檔案 ${file.name}") }
                }
                .onFailure { e -> _ui.update { it.copy(lastError = "刪除失敗：${e.message}") } }
        }
    }

    fun exportDiagnosticJson(): String {
        val cur = _ui.value
        val extra = JSONObject()
            .put("status", cur.status.name)
            .put("isMockMode", cur.isMockMode)
            .put("host", "${cur.host}:${cur.port}")
            .put("cameraModel", cur.info.model)
            .put("firmware", cur.info.firmwareVersion)
            .put("batteryLevel", cur.state.batteryLevel?.toDouble() ?: -1.0)
            .put("captureStatus", cur.state.captureStatus)
            .put("watchdogEnabled", cur.watchdogEnabled)
            .put("watchdogLimitSec", cur.watchdogLimitSec)
            .put("watchdogRotations", cur.watchdogRotations)
        return EventLog.exportJson(extra)
    }

    @SuppressLint("MissingPermission")
    private fun readLastLocationOrNull(): Location? {
        val fine = ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(appContext, android.Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != 0 && coarse != 0) return null
        val lm = appContext.getSystemService(LocationManager::class.java) ?: return null
        return runCatching {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()
    }

    private fun updateNotification(model: String, st: CameraState) {
        if (_ui.value.status != ConnectionStatus.CONNECTED) return
        val batStr = st.batteryLevel?.let { "${(it * 100).toInt()}%" } ?: "--"
        val modeStr = if (st.isRecording) "● 錄影中 ${st.recordedTimeSec}s" else "待命中"
        CameraLinkService.update(
            context = appContext,
            title = "$model · $modeStr",
            subtitle = "電量 $batStr | 20分防斷錄保護已啟用",
            isRecording = st.isRecording,
        )
    }

    @Suppress("DEPRECATION")
    private fun vibratePulse(short: Boolean) {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                appContext.getSystemService(Vibrator::class.java)
            } ?: return
            val ms = if (short) 45L else 120L
            vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private companion object {
        const val PREF_SSID = "ssid"
        const val PREF_PASS = "pass"
        const val PREF_WATCHDOG_EN = "watchdog_en"
        const val PREF_WATCHDOG_SEC = "watchdog_sec"
        const val PREF_GPS = "attach_gps"
        const val PREF_VOL_SHUTTER = "vol_shutter"
        const val PREF_SEAM_GUIDE = "seam_guide"
    }
}
