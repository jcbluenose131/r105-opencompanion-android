package com.r105opencompanion.app.osc

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

class OscException(val code: String, override val message: String) : IOException("$code: $message")

/**
 * HTTP/JSON client for LG 360 CAM (LG-R105) Google Open Spherical Camera (OSC) API on port 6624.
 * All sockets optionally bind to a [Network] handle so Android keeps cellular 5G active on S25 Ultra.
 */
class R105OscClient(
    private val host: String = R105Protocol.DEFAULT_HOST,
    private val port: Int = R105Protocol.DEFAULT_PORT,
    val network: Network? = null,
    private val connectTimeoutMs: Int = 5000,
    private val readTimeoutMs: Int = 15000,
) {
    private val baseUrl = "http://$host:$port"

    suspend fun getInfo(): CameraInfo = withContext(Dispatchers.IO) {
        val (status, _, bytes) = request("GET", "/osc/info")
        if (status !in 200..299) throw OscException("http_$status", "GET /osc/info failed ($status)")
        val raw = bytes.toString(Charsets.UTF_8)
        val json = JSONObject(raw)
        val apiList = buildList {
            json.optJSONArray("api")?.let { arr ->
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
        }
        val levels = buildList {
            json.optJSONArray("apiLevel")?.let { arr ->
                for (i in 0 until arr.length()) add(arr.optInt(i))
            }
        }
        CameraInfo(
            manufacturer = json.optString("manufacturer", "LG Electronics"),
            model = json.optString("model", "LG-R105"),
            serialNumber = json.optString("serialNumber", ""),
            firmwareVersion = json.optString("firmwareVersion", ""),
            apiSupported = apiList,
            apiLevel = levels,
            rawJson = raw,
        )
    }

    suspend fun getState(): CameraState = withContext(Dispatchers.IO) {
        val (status, _, bytes) = request("POST", "/osc/state", "{}")
        if (status !in 200..299) throw OscException("http_$status", "POST /osc/state failed ($status)")
        val raw = bytes.toString(Charsets.UTF_8)
        val json = JSONObject(raw)
        val st = json.optJSONObject("state") ?: JSONObject()
        val bat = if (st.has("batteryLevel") && !st.isNull("batteryLevel")) {
            st.optDouble("batteryLevel", -1.0).toFloat().takeIf { it >= 0f }
        } else null
        val capStatus = st.optString("_captureStatus", st.optString("captureStatus", "idle"))
        val latest = st.optString("_latestFileUrl", st.optString("latestFileUri", "")).ifEmpty { null }
        val recTime = st.optInt("_recordedTime", st.optInt("recordedTime", 0))
        val activeSid = st.optString("sessionId", "").ifBlank { null }
        CameraState(
            fingerprint = json.optString("fingerprint", ""),
            batteryLevel = bat,
            captureStatus = capStatus,
            latestFileUri = latest,
            recordedTimeSec = recTime,
            sessionId = activeSid,
            rawJson = raw,
        )
    }

    suspend fun startSession(): String {
        val res = executeCommand("camera.startSession")
        return res.optString("sessionId", "")
    }

    suspend fun closeSession(sessionId: String) {
        if (sessionId.isBlank()) return
        runCatching { executeCommand("camera.closeSession", JSONObject().put("sessionId", sessionId)) }
    }

    suspend fun syncDateTimeZone(sessionId: String? = null, dateTimeZone: String = R105Protocol.formatDateTimeZone()) {
        val opts = JSONObject().put("dateTimeZone", dateTimeZone)
        setOptions(opts, sessionId)
    }

    suspend fun getOptions(sessionId: String? = null): CameraOptionsSnapshot {
        val fullNames = JSONArray(
            listOf(
                "captureMode",
                "captureModeSupport",
                "_cameraId",
                "_cameraIdSupport",
                "whiteBalance",
                "whiteBalanceSupport",
                "exposureCompensation",
                "exposureProgram",
                "_lgISO",
                "_lgShutterSpeed",
                "fileFormat",
                "remainingVideoMinutes",
                "remainingSpace",
                "sleepDelay",
                "dateTimeZone",
            )
        )
        val coreNames = JSONArray(
            listOf(
                "captureMode",
                "captureModeSupport",
                "whiteBalance",
                "exposureCompensation",
                "remainingVideoMinutes",
                "remainingSpace",
            )
        )
        val res = runCatching { executeCommand("camera.getOptions", JSONObject().put("optionNames", fullNames)) }
            .recoverCatching { executeCommand("camera.getOptions", JSONObject().put("optionNames", coreNames)) }
            .getOrNull() ?: JSONObject()
        val opts = res.optJSONObject("options") ?: JSONObject()
        val fmt = opts.optJSONObject("fileFormat")
        return CameraOptionsSnapshot(
            captureMode = opts.optString("captureMode", "image"),
            captureModeSupport = jsonArrayToList(opts.optJSONArray("captureModeSupport")).ifEmpty { listOf("image", "video") },
            cameraId = opts.optString("_cameraId", "full-rear-camera"),
            cameraIdSupport = jsonArrayToList(opts.optJSONArray("_cameraIdSupport")),
            exposureProgram = opts.optInt("exposureProgram", 2),
            whiteBalance = opts.optString("whiteBalance", "auto"),
            whiteBalanceSupport = jsonArrayToList(opts.optJSONArray("whiteBalanceSupport"))
                .ifEmpty { listOf("auto", "daylight", "cloudy-daylight", "incandescent", "fluorescent") },
            exposureCompensation = opts.optDouble("exposureCompensation", 0.0),
            lgIso = opts.optInt("_lgISO", 0),
            lgShutterSpeed = opts.optString("_lgShutterSpeed", "0"),
            fileFormatWidth = fmt?.optInt("width", 0) ?: 0,
            fileFormatHeight = fmt?.optInt("height", 0) ?: 0,
            remainingVideoMinutes = opts.optInt("remainingVideoMinutes", -1),
            remainingSpaceBytes = opts.optLong("remainingSpace", -1L),
            sleepDelaySec = opts.optInt("sleepDelay", 300),
            dateTimeZone = opts.optString("dateTimeZone", ""),
            rawJson = opts.toString(),
        )
    }

    suspend fun setOptions(options: JSONObject, sessionId: String? = null): JSONObject {
        val noSidParams = JSONObject().put("options", options)
        return try {
            executeCommand("camera.setOptions", noSidParams)
        } catch (e: OscException) {
            if (!sessionId.isNullOrBlank()) {
                executeCommand("camera.setOptions", JSONObject().put("options", options).put("sessionId", sessionId))
            } else {
                val freshSid = runCatching { startSession() }.getOrNull() ?: throw e
                executeCommand("camera.setOptions", JSONObject().put("options", options).put("sessionId", freshSid))
            }
        }
    }

    suspend fun takePicture(sessionId: String? = null): String? {
        val params = JSONObject()
        if (!sessionId.isNullOrBlank()) params.put("sessionId", sessionId)
        val res = executeCommand("camera.takePicture", params, pollTimeoutMs = 20_000L)
        return res.optString("fileUri", res.optString("fileUrl", "")).ifEmpty { null }
    }

    suspend fun startCapture(sessionId: String? = null): JSONObject {
        val params = JSONObject()
        if (!sessionId.isNullOrBlank()) params.put("sessionId", sessionId)
        return executeCommand("camera.startCapture", params)
    }

    suspend fun stopCapture(sessionId: String? = null): List<String> {
        val params = JSONObject()
        if (!sessionId.isNullOrBlank()) params.put("sessionId", sessionId)
        val res = executeCommand("camera.stopCapture", params, pollTimeoutMs = 20_000L)
        val urls = jsonArrayToList(res.optJSONArray("fileUrls"))
        if (urls.isNotEmpty()) return urls
        val single = res.optString("fileUri", res.optString("fileUrl", ""))
        return if (single.isNotEmpty()) listOf(single) else emptyList()
    }

    /** Triggers real-time ~15fps H.264/MPEG-TS preview over UDP port 1234 using a fresh session. */
    suspend fun startPreviewUdp(sessionId: String? = null): String? {
        val freshSid = runCatching { startSession() }.getOrNull() ?: sessionId
        val params = JSONObject()
        if (!freshSid.isNullOrBlank()) params.put("sessionId", freshSid)
        executeCommand("camera._startPreview", params)
        return freshSid
    }

    suspend fun stopPreviewUdp(sessionId: String? = null) {
        val params = JSONObject()
        if (!sessionId.isNullOrBlank()) params.put("sessionId", sessionId)
        runCatching { executeCommand("camera._stopPreview", params) }
    }

    suspend fun listFiles(entryCount: Int = 50, startPosition: Int = 0): List<CameraFile> {
        val params = JSONObject()
            .put("fileType", "all")
            .put("startPosition", startPosition)
            .put("entryCount", entryCount)
            .put("maxThumbSize", 0)
        val res = try {
            executeCommand("camera.listFiles", params)
        } catch (_: OscException) {
            val imgParams = JSONObject().put("entryCount", entryCount).put("maxSize", 0)
            executeCommand("camera.listImages", imgParams)
        }
        val entries = res.optJSONArray("entries") ?: return emptyList()
        return buildList {
            for (i in 0 until entries.length()) {
                val e = entries.optJSONObject(i) ?: continue
                val uri = e.optString("fileUrl", e.optString("fileUri", ""))
                if (uri.isBlank()) continue
                add(
                    CameraFile(
                        name = e.optString("name", uri.substringAfterLast('/')),
                        fileUri = uri,
                        sizeBytes = e.optLong("size", 0L),
                        dateTimeZone = e.optString("dateTimeZone", e.optString("dateTime", "")),
                        width = e.optInt("width", 0),
                        height = e.optInt("height", 0),
                        isProcessed = e.optBoolean("isProcessed", true),
                    )
                )
            }
        }
    }

    suspend fun getImage(fileUri: String, maxSize: Int = 0): ByteArray = withContext(Dispatchers.IO) {
        val params = JSONObject().put("fileUri", fileUri)
        if (maxSize > 0) params.put("maxSize", maxSize)
        val payload = JSONObject().put("name", "camera.getImage").put("parameters", params).toString()
        val (status, contentType, bytes) = request("POST", "/osc/commands/execute", payload, customReadTimeoutMs = 60_000)
        if (status !in 200..299 || (!contentType.startsWith("image/") && !contentType.startsWith("video/") && !contentType.startsWith("application/octet-stream"))) {
            val preview = bytes.decodeToString(0, minOf(bytes.size, 300))
            throw OscException("download_$status", "getImage failed ($status, $contentType): $preview")
        }
        bytes
    }

    /**
     * Streams a full-size video or photo over Wi-Fi directly into [destFile] to avoid heap OOM.
     * Uses direct HTTP GET (`http://192.168.43.1:6624/media/e/...`) for `/media/` paths on real R105
     * (faster, zero OSC overhead, Accept-Ranges supported) and falls back to POST `camera.getImage`.
     */
    suspend fun downloadFileToFile(
        fileUri: String,
        destFile: java.io.File,
        onBytes: (Long, Long) -> Unit = { _, _ -> },
    ): Long = withContext(Dispatchers.IO) {
        val canDirectGet = fileUri.startsWith("http://") || fileUri.startsWith("https://") || fileUri.startsWith("/")
        if (canDirectGet) {
            val directUrl = if (fileUri.startsWith("/")) URL("$baseUrl$fileUri") else URL(fileUri)
            val getResult = runCatching {
                val conn = (if (network != null) network.openConnection(directUrl) else directUrl.openConnection()) as HttpURLConnection
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = 180_000
                conn.requestMethod = "GET"
                conn.useCaches = false
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw OscException("download_$code", "GET download failed ($code)")
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        destFile.outputStream().use { out ->
                            val buf = ByteArray(65_536)
                            var copied = 0L
                            while (true) {
                                val r = input.read(buf)
                                if (r < 0) break
                                out.write(buf, 0, r)
                                copied += r
                                onBytes(copied, total)
                            }
                            return@runCatching copied
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }
            if (getResult.isSuccess) return@withContext getResult.getOrThrow()
        }

        val execUrl = URL("$baseUrl/osc/commands/execute")
        val conn = (if (network != null) network.openConnection(execUrl) else execUrl.openConnection()) as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = 180_000
        conn.useCaches = false
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val payload = JSONObject()
                .put("name", "camera.getImage")
                .put("parameters", JSONObject().put("fileUri", fileUri))
                .toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw OscException("download_$code", "Streaming download failed ($code)")
            }
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                destFile.outputStream().use { out ->
                    val buf = ByteArray(65_536)
                    var copied = 0L
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        copied += r
                        onBytes(copied, total)
                    }
                    return@withContext copied
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun getThumbnail(fileUri: String): ByteArray {
        val res = executeCommand("camera._getThumbnail", JSONObject().put("fileUri", fileUri))
        val b64 = res.optString("_thumbnail", res.optString("thumbnail", ""))
        if (b64.isBlank()) throw OscException("no_thumbnail", "Camera returned empty thumbnail for $fileUri")
        return Base64.getDecoder().decode(b64)
    }

    suspend fun getLivePreviewFrame(): ByteArray = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("name", "camera.getLivePreview").put("parameters", JSONObject()).toString()
        val (status, contentType, bytes) = request("POST", "/osc/commands/execute", payload, customReadTimeoutMs = 10_000)
        if (status in 200..299 && contentType.startsWith("image/")) {
            return@withContext bytes
        }
        if (status in 200..299 && contentType.contains("multipart")) {
            val extracted = extractFirstJpeg(bytes)
            if (extracted != null) return@withContext extracted
        }
        val preview = bytes.decodeToString(0, minOf(bytes.size, 240))
        throw OscException("preview_$status", "Live preview frame unavailable ($status, $contentType): $preview")
    }

    private fun extractFirstJpeg(data: ByteArray): ByteArray? {
        var soi = -1
        for (i in 0 until data.size - 1) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte()) {
                soi = i
                break
            }
        }
        if (soi < 0) return null
        for (i in soi + 2 until data.size - 1) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD9.toByte()) {
                return data.copyOfRange(soi, i + 2)
            }
        }
        return null
    }

    suspend fun deleteFile(fileUri: String) {
        executeCommand("camera.delete", JSONObject().put("fileUrls", JSONArray().put(fileUri)).put("fileUri", fileUri))
    }

    suspend fun executeCommand(
        name: String,
        parameters: JSONObject = JSONObject(),
        pollIntervalMs: Long = 350L,
        pollTimeoutMs: Long = 15_000L,
    ): JSONObject {
        val payload = JSONObject()
            .put("name", name)
            .put("parameters", parameters)
            .toString()
        val (status, _, bytes) = withContext(Dispatchers.IO) { request("POST", "/osc/commands/execute", payload) }
        val raw = bytes.toString(Charsets.UTF_8)
        if (raw.isBlank()) throw OscException("empty_$status", "$name returned empty body ($status)")
        var json = JSONObject(raw)
        val deadline = System.currentTimeMillis() + pollTimeoutMs
        while (json.optString("state") == "inProgress") {
            if (System.currentTimeMillis() > deadline) {
                throw OscException("timeout", "Command $name timed out waiting for completion")
            }
            delay(pollIntervalMs)
            val cmdId = json.optString("id", "")
            val statusBody = JSONObject().put("id", cmdId).toString()
            val (stCode, _, stBytes) = withContext(Dispatchers.IO) { request("POST", "/osc/commands/status", statusBody) }
            if (stCode !in 200..299 && stBytes.isEmpty()) {
                throw OscException("status_$stCode", "Command status failed for $name")
            }
            json = JSONObject(stBytes.toString(Charsets.UTF_8))
        }
        if (json.optString("state") == "error") {
            val err = json.optJSONObject("error")
            throw OscException(
                err?.optString("code", "osc_error") ?: "osc_error",
                err?.optString("message", json.toString()) ?: "$name failed",
            )
        }
        return json.optJSONObject("results") ?: JSONObject()
    }

    private fun request(
        method: String,
        path: String,
        jsonBody: String? = null,
        customReadTimeoutMs: Int = readTimeoutMs,
    ): Triple<Int, String, ByteArray> {
        val url = URL("$baseUrl$path")
        val conn = (if (network != null) network.openConnection(url) else url.openConnection()) as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = customReadTimeoutMs
        conn.requestMethod = method
        conn.useCaches = false
        try {
            if (jsonBody != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty().lowercase()
            val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val out = ByteArrayOutputStream()
            stream?.use { it.copyTo(out) }
            return Triple(code, contentType, out.toByteArray())
        } catch (e: IOException) {
            throw OscException("io_error", "OSC $path failed: ${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) add(v)
            }
        }
    }
}
