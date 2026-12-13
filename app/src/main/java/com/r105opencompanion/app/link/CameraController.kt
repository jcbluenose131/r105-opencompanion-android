package com.r105opencompanion.app.link

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Surface
import androidx.core.content.ContextCompat
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.media.Jpeg360
import com.r105opencompanion.app.media.LocalMediaItem
import com.r105opencompanion.app.media.MediaPipelineManager
import com.r105opencompanion.app.media.MediaSaver
import com.r105opencompanion.app.media.MediaSyncState
import com.r105opencompanion.app.media.liveview.UdpLiveViewEngine
import com.r105opencompanion.app.media.reframe.EasingMode
import com.r105opencompanion.app.media.reframe.ReframeAspect
import com.r105opencompanion.app.media.reframe.ReframeKeyframe
import com.r105opencompanion.app.media.stitch.CalibrationProfile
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
import java.io.File
import java.util.Locale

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
    val playerVideoUri: String? = null,
    val playerVideoName: String = "",
    val lastRecordedCameraFile: CameraFile? = null,
    // Phase 2: Local/OTG SAF index & GPU Stitch Queue + Calibration
    val calibration: CalibrationProfile = CalibrationProfile(),
    val seamPreviewBitmap: Bitmap? = null,
    val localMedia: List<LocalMediaItem> = emptyList(),
    val savedSafTreeUri: String? = null,
    val freeSpaceGb: Double = 0.0,
    val deviceBatteryPct: Int = 100,
    val deviceCharging: Boolean = false,
    val deviceThermalOk: Boolean = true,
    val stitchOnlyWhenCharging: Boolean = false,
    val stitchDownmixStereo: Boolean = false,
    val stitchQueueRunning: Boolean = false,
    val stitchStatusText: String = "",
    // Phase 3: UDP 1234 Real-Time Live View (defaults false -> reliable HTTP 1280x768 preview; can enable UDP in Tools)
    val useUdpLiveView: Boolean = false,
    val isUdpLiveActive: Boolean = false,
    // Phase 4: 360 Reframe Editor
    val reframeSourceUri: String? = null,
    val reframeSourceName: String = "",
    val availableStitchedVideos: List<Pair<String, String>> = emptyList(),
    val reframeKeyframes: List<ReframeKeyframe> = listOf(
        ReframeKeyframe(0L, 0f, 0f, 0f, 90f, false),
        ReframeKeyframe(4000L, 90f, 0f, 0f, 90f, false),
    ),
    val reframeAspect: ReframeAspect = ReframeAspect.PORTRAIT_9_16,
    val reframeEasing: EasingMode = EasingMode.EASE_IN_OUT,
    val reframeExporting: Boolean = false,
    val reframeProgress: Float = 0f,
    val lastReframeUri: String? = null,
    val lastReframeName: String = "",
    val bannerMessage: String? = null,
    val lastError: String? = null,
)

class CameraController(private val appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = appContext.getSharedPreferences("r105_settings", Context.MODE_PRIVATE)
    private val cameraNetwork = CameraNetwork(appContext)
    private val mediaPipeline = MediaPipelineManager(appContext, scope)
    private val udpLiveView = UdpLiveViewEngine()

    private var client: R105OscClient? = null
    private var mockServer: MockR105Server? = null
    private var sessionId: String? = null
    private var pollJob: Job? = null
    private var previewJob: Job? = null
    private var watchdogBusy = false

    private val _ui = MutableStateFlow(
        run {
            val savedSsid = prefs.getString(PREF_SSID, "").orEmpty()
            val health = mediaPipeline.readDeviceHealth()
            CompanionUiState(
                ssid = savedSsid,
                passphrase = prefs.getString(PREF_PASS, "").orEmpty(),
                watchdogEnabled = prefs.getBoolean(PREF_WATCHDOG_EN, true),
                watchdogLimitSec = prefs.getInt(PREF_WATCHDOG_SEC, R105Protocol.DEFAULT_WATCHDOG_SEC),
                attachPhoneGps = prefs.getBoolean(PREF_GPS, true),
                volumeShutterEnabled = prefs.getBoolean(PREF_VOL_SHUTTER, true),
                showSeamGuide = prefs.getBoolean(PREF_SEAM_GUIDE, false),
                calibration = mediaPipeline.calibrationStore.load(savedSsid),
                localMedia = mediaPipeline.indexStore.loadSnapshot(),
                savedSafTreeUri = mediaPipeline.indexStore.savedTreeUri,
                freeSpaceGb = health.freeSpaceGb,
                deviceBatteryPct = health.batteryPct,
                deviceCharging = health.isCharging,
                deviceThermalOk = health.thermalOk,
                stitchOnlyWhenCharging = prefs.getBoolean(PREF_STITCH_CHARGING, false),
                stitchDownmixStereo = prefs.getBoolean(PREF_STITCH_STEREO, false),
                useUdpLiveView = prefs.getBoolean(PREF_USE_UDP_LIVE, false),
            )
        }
    )
    val ui: StateFlow<CompanionUiState> = _ui.asStateFlow()

    init {
        refreshStitchedVideos()
    }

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
            val st = osc.getState()
            val sid = runCatching { osc.startSession() }.getOrNull()?.takeIf { it.isNotBlank() } ?: st.sessionId
            sessionId = sid
            // Always synchronize camera RTC clock immediately upon connect
            val syncErr = runCatching { osc.syncDateTimeZone(sid) }.exceptionOrNull()
            if (syncErr != null) EventLog.log("RTC 時間同步略過: ${syncErr.message}") else EventLog.log("已自動同步手機精確時區至 R105")
            val opts = osc.getOptions(sid)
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
                    calibration = mediaPipeline.calibrationStore.load(curSsidOrModel(info)),
                    bannerMessage = if (mock) "Mock 模擬模式已連線（真實 OSC Socket + 360° 檢視器測試）" else "已連線至 ${info.model}（已同步時區）",
                    lastError = null,
                )
            }
            vibrateCode(2, short = true)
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
        stopUdpLiveView()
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
        stopUdpLiveView()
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
                    vibrateCode(3, short = false)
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
                    val list = runCatching { osc.listFiles() }.getOrDefault(_ui.value.files)
                    val newestVideo = list.firstOrNull { it.kind == FileKind.VIDEO }
                        ?: saved.firstOrNull()?.let { uri -> CameraFile(name = uri.substringAfterLast('/'), fileUri = uri) }
                    _ui.update {
                        it.copy(
                            state = freshState,
                            files = list,
                            lastRecordedCameraFile = newestVideo,
                            bannerMessage = "■ 錄影已停止並安全寫入 SD 卡，可下方一鍵自動縫合播放！",
                        )
                    }
                    updateNotification(_ui.value.info.model, freshState)
                } else {
                    // Crucial safety: stop live preview AND switch LG-R105 captureMode to video first
                    stopLivePreview()
                    stopUdpLiveView()
                    ensureCaptureMode(osc, "video")
                    osc.startCapture(sessionId)
                    vibrateCode(2, short = true)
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
        _ui.update { it.copy(isLivePreviewActive = true, isUdpLiveActive = false) }
        previewJob = scope.launch {
            val endAt = if (peekSeconds > 0) System.currentTimeMillis() + peekSeconds * 1000L else Long.MAX_VALUE
            var failStreak = 0
            while (_ui.value.isLivePreviewActive && System.currentTimeMillis() < endAt) {
                val res = runCatching { osc.getLivePreviewFrame() }
                val frame = res.getOrNull()
                if (frame != null && frame.isNotEmpty()) {
                    failStreak = 0
                    _ui.update { it.copy(previewFrame = frame) }
                } else {
                    failStreak++
                    val err = res.exceptionOrNull()?.message
                    if (failStreak == 1 && !err.isNullOrBlank()) {
                        EventLog.log("HTTP 即時預覽取幀失敗: $err")
                    }
                    if (failStreak >= 4) {
                        _ui.update {
                            it.copy(
                                isLivePreviewActive = false,
                                bannerMessage = "即時預覽暫時無回應（$err），可直接拍照／錄影不受影響",
                            )
                        }
                        break
                    }
                }
                delay(120L)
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

    fun toggleLensMode() {
        val osc = client ?: return
        val curOpts = _ui.value.options
        val supported = curOpts.cameraIdSupport
        if (supported.isNotEmpty() && !(supported.any { it.startsWith("full") } && supported.any { it.startsWith("half") })) {
            _ui.update { it.copy(bannerMessage = "目前相機韌體回報切換清單未含雙鏡/單鏡切換：${supported.joinToString()}") }
            return
        }
        val nextId = if (curOpts.is360Mode) {
            supported.firstOrNull { it.startsWith("half") } ?: "half-rear-camera"
        } else {
            supported.firstOrNull { it.startsWith("full") } ?: "full-rear-camera"
        }
        scope.launch {
            stopLivePreview()
            stopUdpLiveView()
            runCatching { osc.setOptions(JSONObject().put("_cameraId", nextId), sessionId) }
                .onSuccess {
                    val opts = runCatching { osc.getOptions(sessionId) }.getOrNull() ?: curOpts.copy(cameraId = nextId)
                    _ui.update { it.copy(options = opts, bannerMessage = if (opts.is360Mode) "已切換 360° 雙鏡頭全景" else "已切換 180° 廣角單鏡頭") }
                }
                .onFailure { e ->
                    EventLog.log("切換鏡頭模式受限：${e.message}")
                    _ui.update { it.copy(bannerMessage = "此韌體狀態暫不支援切換 _cameraId，已維持 360° 全景模式（可直接拍照錄影）") }
                }
        }
    }

    fun setManualExposure(iso: Int, shutter: String, wb: String, ev: Double) {
        val osc = client ?: return
        scope.launch {
            val manual = iso > 0 || (shutter != "0" && shutter.isNotBlank())
            val body = JSONObject()
                .put("exposureProgram", if (manual) 1 else 2)
                .put("_lgISO", iso)
                .put("_lgShutterSpeed", shutter)
                .put("whiteBalance", wb)
                .put("exposureCompensation", ev)
            runCatching { osc.setOptions(body, sessionId) }
                .onSuccess {
                    val opts = osc.getOptions(sessionId)
                    _ui.update { it.copy(options = opts, bannerMessage = if (manual) "已套用手動曝光 ISO=$iso 快門=$shutter" else "已恢復自動曝光 (Auto)") }
                }
                .onFailure { e -> _ui.update { it.copy(lastError = "設定曝光失敗：${e.message}") } }
        }
    }

    fun setSleepDelay(seconds: Int) {
        val osc = client ?: return
        scope.launch {
            runCatching { osc.setOptions(JSONObject().put("sleepDelay", seconds), sessionId) }
                .onSuccess {
                    val opts = osc.getOptions(sessionId)
                    _ui.update { it.copy(options = opts, bannerMessage = if (seconds == 0) "已設為禁止自動休眠" else "相機休眠時間已設為 ${seconds} 秒") }
                }
                .onFailure { e -> _ui.update { it.copy(lastError = "設定休眠時間失敗：${e.message}") } }
        }
    }

    fun syncClockNow() {
        val osc = client ?: return
        scope.launch {
            runCatching { osc.syncDateTimeZone(sessionId) }
                .onSuccess {
                    val opts = runCatching { osc.getOptions(sessionId) }.getOrDefault(_ui.value.options)
                    _ui.update { it.copy(options = opts, bannerMessage = "⏱ 已同步手機精確時區到 LG-R105") }
                }
                .onFailure { e -> _ui.update { it.copy(lastError = "校正時間失敗：${e.message}") } }
        }
    }

    fun startOfflineLongRecord() {
        val osc = client ?: return
        scope.launch {
            _ui.update { it.copy(isBusy = true, busyText = "啟動脫機長錄防護…", lastError = null) }
            try {
                stopLivePreview()
                stopUdpLiveView()
                ensureCaptureMode(osc, "video")
                osc.startCapture(sessionId)
                vibrateCode(3, short = false)
                val freshState = runCatching { osc.getState() }.getOrDefault(_ui.value.state.copy(captureStatus = "shooting"))
                EventLog.log("🔥 已啟動「脫機盲錄」：可斷開 Wi-Fi 獨立長錄")
                _ui.update {
                    it.copy(
                        state = freshState,
                        bannerMessage = "🔥 已啟動「脫機盲錄」！現在可安心關閉手機 Wi-Fi 讓 R105 獨立錄影；結束時重連按停止即可。",
                    )
                }
                updateNotification(_ui.value.info.model, freshState)
            } catch (e: Exception) {
                _ui.update { it.copy(lastError = "脫機盲錄啟動失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    // --- Phase 3: Real-Time UDP 1234 Live View ---

    fun setUseUdpLiveView(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_USE_UDP_LIVE, enabled).apply()
        if (!enabled) stopUdpLiveView()
        _ui.update { it.copy(useUdpLiveView = enabled) }
    }

    fun requestLivePreviewToggle() {
        if (_ui.value.isUdpLiveActive || _ui.value.isLivePreviewActive) {
            stopUdpLiveView()
            stopLivePreview()
            return
        }
        if (_ui.value.state.isRecording) {
            _ui.update { it.copy(bannerMessage = "錄影中已停用即時預覽以防 R105 過熱斷線") }
            return
        }
        if (_ui.value.useUdpLiveView && !_ui.value.isMockMode) {
            // Setting isUdpLiveActive = true mounts LiveViewGlSurface which invokes startUdpLiveView(surface)
            _ui.update { it.copy(isUdpLiveActive = true) }
        } else {
            toggleLivePreview(peekSeconds = 0)
        }
    }

    fun startUdpLiveView(surface: Surface) {
        val osc = client ?: return
        if (_ui.value.status != ConnectionStatus.CONNECTED) return
        if (_ui.value.state.isRecording) return
        if (_ui.value.isMockMode) {
            _ui.update { it.copy(isUdpLiveActive = false) }
            if (!_ui.value.isLivePreviewActive) toggleLivePreview()
            return
        }
        stopLivePreview()
        _ui.update { it.copy(isUdpLiveActive = true) }
        scope.launch {
            runCatching { osc.startPreviewUdp(sessionId) }
                .onSuccess { freshSid ->
                    if (!freshSid.isNullOrBlank()) sessionId = freshSid
                    udpLiveView.start(
                        scope = scope,
                        outputSurface = surface,
                        network = cameraNetwork.activeNetwork,
                        onTimeoutRestart = {
                            scope.launch {
                                osc.stopPreviewUdp(sessionId)
                                delay(250L)
                                runCatching { osc.startPreviewUdp(sessionId) }
                            }
                        },
                        onError = {
                            _ui.update { it.copy(isUdpLiveActive = false) }
                            if (!_ui.value.isLivePreviewActive) toggleLivePreview()
                        },
                    )
                }
                .onFailure { e ->
                    EventLog.log("此機型 UDP 1234 未啟用，自動切換 HTTP 即時預覽: ${e.message}")
                    _ui.update { it.copy(isUdpLiveActive = false, bannerMessage = "已自動切換至 HTTP 即時預覽模式") }
                    toggleLivePreview(peekSeconds = 0)
                }
        }
    }

    fun stopUdpLiveView() {
        udpLiveView.stop()
        if (_ui.value.isUdpLiveActive) {
            val osc = client
            val sid = sessionId
            if (osc != null) {
                scope.launch { osc.stopPreviewUdp(sid) }
            }
            _ui.update { it.copy(isUdpLiveActive = false) }
        }
    }

    // --- Interactive 360° Video Player & Default Auto-Stitch ---

    fun openVideoPlayer(uriString: String, displayName: String) {
        _ui.update {
            it.copy(
                playerVideoUri = uriString,
                playerVideoName = displayName,
                reframeSourceUri = uriString,
                reframeSourceName = displayName,
            )
        }
    }

    fun closeVideoPlayer() {
        _ui.update { it.copy(playerVideoUri = null, playerVideoName = "") }
    }

    /**
     * One-tap Wi-Fi video preview: reuses cached stitched 360° MP4 if already stitched,
     * otherwise streams raw video from R105 (HTTP GET), GPU-stitches with Spatial V2 + 5.1 AAC,
     * and opens the interactive 360° video player immediately.
     */
    fun openCameraVideoWithAutoStitch(file: CameraFile) {
        val osc = client ?: return
        scope.launch(Dispatchers.IO) {
            // 1. Check if this exact filename already has a stitched 360° file locally
            val existing = _ui.value.localMedia.firstOrNull {
                it.name == file.name && it.state == MediaSyncState.STITCHED_360 && !it.stitchedUri.isNullOrBlank()
            }
            if (existing != null) {
                val uri = Uri.parse(existing.stitchedUri!!)
                val readable = runCatching { appContext.contentResolver.openFileDescriptor(uri, "r")?.close(); true }.getOrDefault(false)
                if (readable) {
                    openVideoPlayer(existing.stitchedUri, "${file.name.substringBeforeLast('.')}_360.mp4")
                    return@launch
                }
            }

            _ui.update { it.copy(isBusy = true, busyText = "1/2 正在下載 ${file.name}…", lastError = null) }
            try {
                val dir = File(appContext.filesDir, "raw_imports").apply { mkdirs() }
                val dest = File(dir, file.name)
                if (!dest.exists() || (file.sizeBytes > 0 && dest.length() != file.sizeBytes)) {
                    osc.downloadFileToFile(file.fileUri, dest) { copied, total ->
                        val mb = "%.1f".format(copied / (1024.0 * 1024.0))
                        val pctStr = if (total > 0) " (${((copied * 100) / total).coerceIn(0, 100)}%)" else ""
                        _ui.update { it.copy(busyText = "1/2 正在從相機下載 ${file.name}… $mb MB$pctStr") }
                    }
                }
                val updated = mediaPipeline.registerLocalFile(_ui.value.localMedia, dest, FileKind.VIDEO)
                val localItem = updated.first()
                _ui.update { it.copy(localMedia = updated, busyText = "2/2 正在 GPU 自動縫合 360°… 0%") }

                val locIso = if (_ui.value.attachPhoneGps) readIso6709LocationOrNull() else null
                val res = com.r105opencompanion.app.media.stitch.DualFisheyeVideoStitcher.stitch(
                    context = appContext,
                    sourceUri = Uri.fromFile(dest),
                    sourceName = file.name,
                    sourceSizeBytes = dest.length(),
                    profile = _ui.value.calibration,
                    downmixToStereo = _ui.value.stitchDownmixStereo,
                    iso6709Location = locIso,
                    onProgress = { frac, _ ->
                        val pct = (frac * 100f).toInt().coerceIn(0, 100)
                        _ui.update { it.copy(busyText = "2/2 正在 GPU 自動縫合 360°… $pct%") }
                    },
                )
                mediaPipeline.indexStore.setState(localItem.fingerprint, MediaSyncState.STITCHED_360, res.publishedUri.toString())
                val doneList = _ui.value.localMedia.map {
                    if (it.id == localItem.id) it.copy(state = MediaSyncState.STITCHED_360, stitchedUri = res.publishedUri.toString(), progress = 1f) else it
                }
                mediaPipeline.indexStore.saveSnapshot(doneList)
                refreshStitchedVideos()
                _ui.update {
                    it.copy(
                        localMedia = doneList,
                        playerVideoUri = res.publishedUri.toString(),
                        playerVideoName = res.outputName,
                        reframeSourceUri = res.publishedUri.toString(),
                        reframeSourceName = res.outputName,
                        bannerMessage = "✅ 已自動縫合並開啟 360° 播放器：${res.outputName}",
                    )
                }
            } catch (e: Exception) {
                EventLog.log("影片自動縫合預覽失敗 (${file.name}): ${e.message}")
                _ui.update { it.copy(lastError = "影片預覽/縫合失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    /** One-tap local/OTG video playback: opens directly if already stitched, otherwise GPU-stitches first. */
    fun openLocalVideoWithAutoStitch(item: LocalMediaItem) {
        scope.launch(Dispatchers.IO) {
            val outName = "${item.name.substringBeforeLast('.')}_360.mp4"
            if (item.state == MediaSyncState.STITCHED_360 && !item.stitchedUri.isNullOrBlank()) {
                val uri = Uri.parse(item.stitchedUri)
                val readable = runCatching { appContext.contentResolver.openFileDescriptor(uri, "r")?.close(); true }.getOrDefault(false)
                if (readable) {
                    openVideoPlayer(item.stitchedUri, outName)
                    return@launch
                }
            }

            _ui.update { it.copy(isBusy = true, busyText = "正在為 ${item.name} 進行 GPU 360° 自動縫合… 0%", lastError = null) }
            try {
                val locIso = if (_ui.value.attachPhoneGps) readIso6709LocationOrNull() else null
                val res = com.r105opencompanion.app.media.stitch.DualFisheyeVideoStitcher.stitch(
                    context = appContext,
                    sourceUri = Uri.parse(item.uriString),
                    sourceName = item.name,
                    sourceSizeBytes = item.sizeBytes,
                    profile = _ui.value.calibration,
                    downmixToStereo = _ui.value.stitchDownmixStereo,
                    iso6709Location = locIso,
                    onProgress = { frac, _ ->
                        val pct = (frac * 100f).toInt().coerceIn(0, 100)
                        _ui.update { it.copy(busyText = "正在為 ${item.name} 進行 GPU 360° 自動縫合… $pct%") }
                    },
                )
                mediaPipeline.indexStore.setState(item.fingerprint, MediaSyncState.STITCHED_360, res.publishedUri.toString())
                val doneList = _ui.value.localMedia.map {
                    if (it.id == item.id) it.copy(state = MediaSyncState.STITCHED_360, stitchedUri = res.publishedUri.toString(), progress = 1f) else it
                }
                mediaPipeline.indexStore.saveSnapshot(doneList)
                refreshStitchedVideos()
                _ui.update {
                    it.copy(
                        localMedia = doneList,
                        playerVideoUri = res.publishedUri.toString(),
                        playerVideoName = res.outputName,
                        reframeSourceUri = res.publishedUri.toString(),
                        reframeSourceName = res.outputName,
                        bannerMessage = "✅ 已自動縫合並開啟 360° 播放器：${res.outputName}",
                    )
                }
            } catch (e: Exception) {
                EventLog.log("本機影片自動縫合失敗 (${item.name}): ${e.message}")
                _ui.update { it.copy(lastError = "影片縫合失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    // --- Phase 2: Dual-Channel Gallery (Wi-Fi + OTG SAF) & GPU Stitching ---

    fun downloadCameraVideoToQueue(file: CameraFile) {
        val osc = client ?: return
        scope.launch(Dispatchers.IO) {
            _ui.update { it.copy(isBusy = true, busyText = "正在經 Wi-Fi 下載 ${file.name} 至縫合佇列…") }
            try {
                val dir = File(appContext.filesDir, "raw_imports").apply { mkdirs() }
                val dest = File(dir, file.name)
                osc.downloadFileToFile(file.fileUri, dest)
                val updated = mediaPipeline.registerLocalFile(_ui.value.localMedia, dest, file.kind)
                _ui.update {
                    it.copy(
                        localMedia = updated,
                        bannerMessage = "✅ 已下載 ${file.name}（${"%.1f".format(dest.length() / (1024.0 * 1024.0))} MB），請切換至「縫合」分頁開始 GPU 360° 轉檔",
                    )
                }
            } catch (e: Exception) {
                _ui.update { it.copy(lastError = "Wi-Fi 下載影片失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    fun scanSafTree(treeUri: Uri) {
        scope.launch(Dispatchers.IO) {
            _ui.update { it.copy(isBusy = true, busyText = "正在掃描 OTG 讀卡機 / SAF 資料夾…") }
            val items = mediaPipeline.scanSafTree(treeUri)
            val health = mediaPipeline.readDeviceHealth()
            _ui.update {
                it.copy(
                    isBusy = false,
                    busyText = "",
                    localMedia = items,
                    savedSafTreeUri = treeUri.toString(),
                    freeSpaceGb = health.freeSpaceGb,
                    deviceBatteryPct = health.batteryPct,
                    deviceCharging = health.isCharging,
                    deviceThermalOk = health.thermalOk,
                    bannerMessage = "📂 已掃描 ${items.size} 筆本機 / OTG 影音檔",
                )
            }
        }
    }

    fun rescanSavedSafTree() {
        val saved = _ui.value.savedSafTreeUri?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return
        scanSafTree(saved)
    }

    fun importLocalUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val updated = mediaPipeline.addImportedUris(_ui.value.localMedia, uris)
            val health = mediaPipeline.readDeviceHealth()
            _ui.update {
                it.copy(
                    localMedia = updated,
                    freeSpaceGb = health.freeSpaceGb,
                    deviceBatteryPct = health.batteryPct,
                    deviceCharging = health.isCharging,
                    deviceThermalOk = health.thermalOk,
                    bannerMessage = "✅ 已匯入 ${uris.size} 筆本機影片／照片至待縫合清單",
                )
            }
        }
    }

    fun enqueueForStitch(item: LocalMediaItem) {
        mediaPipeline.indexStore.setState(item.fingerprint, MediaSyncState.QUEUED)
        val updated = _ui.value.localMedia.map {
            if (it.id == item.id) it.copy(state = MediaSyncState.QUEUED, errorText = null) else it
        }
        mediaPipeline.indexStore.saveSnapshot(updated)
        _ui.update { it.copy(localMedia = updated, bannerMessage = "已加入 GPU 縫合佇列：${item.name}") }
    }

    fun setStitchOnlyWhenCharging(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_STITCH_CHARGING, enabled).apply()
        _ui.update { it.copy(stitchOnlyWhenCharging = enabled) }
    }

    fun setStitchDownmixStereo(downmix: Boolean) {
        prefs.edit().putBoolean(PREF_STITCH_STEREO, downmix).apply()
        _ui.update { it.copy(stitchDownmixStereo = downmix) }
    }

    fun updateCalibration(transform: (CalibrationProfile) -> CalibrationProfile) {
        val next = transform(_ui.value.calibration)
        mediaPipeline.calibrationStore.save(next)
        _ui.update { it.copy(calibration = next) }
    }

    fun resetCalibration() {
        val reset = CalibrationProfile(ssidKey = _ui.value.calibration.ssidKey)
        mediaPipeline.calibrationStore.save(reset)
        _ui.update { it.copy(calibration = reset, bannerMessage = "已重置為 R105 預設雙魚眼校正參數 (FOV 194° · 羽化 14°)") }
    }

    fun generateSeamPreview(sourceUriString: String? = null) {
        val targetUriStr = sourceUriString
            ?: _ui.value.localMedia.firstOrNull { it.kind == FileKind.VIDEO }?.uriString
        if (targetUriStr.isNullOrBlank()) {
            _ui.update { it.copy(lastError = "請先在「相簿 → 本機/OTG」匯入至少一支雙魚眼 MP4") }
            return
        }
        scope.launch {
            _ui.update { it.copy(isBusy = true, busyText = "正在渲染 200% 接縫放大預覽…", lastError = null) }
            try {
                val bmp = mediaPipeline.renderSeamPreview(Uri.parse(targetUriStr), _ui.value.calibration)
                _ui.update { it.copy(seamPreviewBitmap = bmp, bannerMessage = "🔍 已更新 200% 接縫放大預覽") }
            } catch (e: Exception) {
                _ui.update { it.copy(lastError = "預覽渲染失敗：${e.message}") }
            } finally {
                _ui.update { it.copy(isBusy = false, busyText = "") }
            }
        }
    }

    fun refreshDeviceHealth() {
        val health = mediaPipeline.readDeviceHealth()
        _ui.update {
            it.copy(
                freeSpaceGb = health.freeSpaceGb,
                deviceBatteryPct = health.batteryPct,
                deviceCharging = health.isCharging,
                deviceThermalOk = health.thermalOk,
            )
        }
    }

    fun startStitchQueue() {
        refreshDeviceHealth()
        val locIso = if (_ui.value.attachPhoneGps) readIso6709LocationOrNull() else null
        mediaPipeline.startStitchQueue(
            itemsProvider = { _ui.value.localMedia },
            profile = _ui.value.calibration,
            onlyWhenCharging = _ui.value.stitchOnlyWhenCharging,
            downmixToStereo = _ui.value.stitchDownmixStereo,
            iso6709Location = locIso,
            onItemsUpdated = { list -> _ui.update { it.copy(localMedia = list) } },
            onStatus = { running, text, banner, err ->
                _ui.update {
                    it.copy(
                        stitchQueueRunning = running,
                        stitchStatusText = text,
                        bannerMessage = banner ?: it.bannerMessage,
                        lastError = err ?: it.lastError,
                    )
                }
                refreshDeviceHealth()
            },
            onStitchedPublished = { uri, name ->
                refreshStitchedVideos()
                _ui.update {
                    it.copy(
                        reframeSourceUri = uri.toString(),
                        reframeSourceName = name,
                        lastSavedUri = uri.toString(),
                        bannerMessage = "✅ GPU 360° 縫合完成：$name（含 360° 全景標籤，已自動載入「剪輯」分頁）",
                    )
                }
            },
        )
    }

    fun pauseStitchQueue() {
        mediaPipeline.pauseStitchQueue {
            _ui.update { it.copy(stitchQueueRunning = false, stitchStatusText = "已安全暫停佇列") }
        }
    }

    // --- Phase 4: 360 Reframe Editor ---

    fun refreshStitchedVideos() {
        scope.launch(Dispatchers.IO) {
            val found = mediaPipeline.discoverStitchedR105Videos().map { it.first.toString() to it.second }
            _ui.update { cur ->
                val pickedUri = cur.reframeSourceUri ?: found.firstOrNull()?.first
                val pickedName = if (cur.reframeSourceName.isNotBlank()) cur.reframeSourceName else found.firstOrNull()?.second.orEmpty()
                cur.copy(
                    availableStitchedVideos = found,
                    reframeSourceUri = pickedUri,
                    reframeSourceName = pickedName,
                )
            }
        }
    }

    fun setReframeSource(uri: Uri, displayName: String) {
        _ui.update {
            it.copy(
                reframeSourceUri = uri.toString(),
                reframeSourceName = displayName,
                bannerMessage = "已載入 360° 來源：$displayName",
            )
        }
    }

    fun setReframeAspect(aspect: ReframeAspect) {
        _ui.update { it.copy(reframeAspect = aspect) }
    }

    fun setReframeEasing(easing: EasingMode) {
        _ui.update { it.copy(reframeEasing = easing) }
    }

    fun addOrUpdateKeyframe(kf: ReframeKeyframe) {
        val next = (_ui.value.reframeKeyframes.filterNot { it.timeMs == kf.timeMs } + kf).sortedBy { it.timeMs }
        _ui.update { it.copy(reframeKeyframes = next) }
    }

    fun removeKeyframe(timeMs: Long) {
        if (_ui.value.reframeKeyframes.size <= 1) return
        _ui.update { it.copy(reframeKeyframes = it.reframeKeyframes.filterNot { k -> k.timeMs == timeMs }) }
    }

    fun exportReframeVideo() {
        val uriStr = _ui.value.reframeSourceUri ?: run {
            _ui.update { it.copy(lastError = "請先選擇已縫合的 360° 影片") }
            return
        }
        val name = _ui.value.reframeSourceName.ifBlank { "r105_360.mp4" }
        _ui.update { it.copy(reframeExporting = true, reframeProgress = 0f, lastError = null) }
        mediaPipeline.exportReframe(
            sourceUri = Uri.parse(uriStr),
            sourceName = name,
            aspect = _ui.value.reframeAspect,
            keyframes = _ui.value.reframeKeyframes,
            easing = _ui.value.reframeEasing,
            onProgress = { frac -> _ui.update { it.copy(reframeProgress = frac) } },
            onDone = { outUri, outName ->
                _ui.update {
                    it.copy(
                        reframeExporting = false,
                        reframeProgress = 1f,
                        lastReframeUri = outUri.toString(),
                        lastReframeName = outName,
                        bannerMessage = "🎬 已匯出社群短片 $outName（Stereo 48kHz AAC，存於 Movies/R105_Reframe）",
                    )
                }
            },
            onError = { msg ->
                _ui.update { it.copy(reframeExporting = false, lastError = "Reframe 匯出失敗：$msg") }
            },
        )
    }

    private fun curSsidOrModel(info: CameraInfo): String =
        _ui.value.ssid.ifBlank { info.serialNumber.ifBlank { info.model } }

    @SuppressLint("MissingPermission")
    private fun readIso6709LocationOrNull(): String? {
        val loc = readLastLocationOrNull() ?: return null
        val lat = String.format(Locale.US, "%+08.4f", loc.latitude)
        val lon = String.format(Locale.US, "%+09.4f", loc.longitude)
        return "$lat$lon/"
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
        val remMin = _ui.value.options.remainingVideoMinutes
        val sdStr = if (remMin >= 0) " | SD 剩 ${remMin} 分" else ""
        val modeStr = if (st.isRecording) "● 錄影中 ${st.recordedTimeSec}s" else "待命中"
        CameraLinkService.update(
            context = appContext,
            title = "$model · $modeStr",
            subtitle = "電量 $batStr$sdStr | 20分防斷錄保護已啟用",
            isRecording = st.isRecording,
        )
    }

    @Suppress("DEPRECATION")
    private fun vibratePulse(short: Boolean) = vibrateCode(1, short)

    @Suppress("DEPRECATION")
    private fun vibrateCode(count: Int, short: Boolean) {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                appContext.getSystemService(Vibrator::class.java)
            } ?: return
            val pulseMs = if (short) 45L else 130L
            if (count <= 1) {
                vib.vibrate(VibrationEffect.createOneShot(pulseMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                val timings = LongArray(count * 2) { idx -> if (idx == 0) 0L else if (idx % 2 == 1) pulseMs else 75L }
                val amps = IntArray(count * 2) { idx -> if (idx % 2 == 1) VibrationEffect.DEFAULT_AMPLITUDE else 0 }
                vib.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            }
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
        const val PREF_STITCH_CHARGING = "stitch_charging"
        const val PREF_STITCH_STEREO = "stitch_stereo"
        const val PREF_USE_UDP_LIVE = "use_udp_live"
    }
}
