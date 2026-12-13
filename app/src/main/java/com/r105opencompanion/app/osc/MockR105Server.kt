package com.r105opencompanion.app.osc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.r105opencompanion.app.media.Jpeg360
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Embedded loopback HTTP server implementing LG-R105 Open Spherical Camera (OSC) v1/v2.
 * Lets Android unit tests and offline Note20/S25 Ultra verification exercise the real socket
 * client, state polling, RTC dateTimeZone sync, live preview, 360° viewer, and MediaStore export.
 */
class MockR105Server(
    private val sampleJpegProvider: (() -> ByteArray)? = null,
) : Closeable {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { Thread(it, "mock-r105-http").apply { isDaemon = true } }

    private val seq = AtomicInteger(1)
    private var sessionId = "SESS-R105-01"
    var syncedDateTimeZone: String = ""
        private set
    var captureMode: String = "image"
        private set
    var cameraId: String = "full-rear-camera"
        private set
    var whiteBalance: String = "auto"
        private set
    var exposureComp: Double = 0.0
        private set
    var lgIso: Int = 0
        private set
    var lgShutterSpeed: String = "0"
        private set
    var sleepDelaySec: Int = 300
        private set
    var batteryLevel: Float = 0.86f
    var isRecording: Boolean = false
        private set
    private var recordStartMs: Long = 0L

    private val files = CopyOnWriteArrayList<CameraFile>()
    private val cachedJpeg: ByteArray by lazy {
        sampleJpegProvider?.invoke() ?: buildProceduralEquirectJpeg()
    }

    val port: Int
        get() = serverSocket?.localPort ?: 0

    fun start(): Int {
        if (running.get()) return port
        val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        running.set(true)
        files.clear()
        files.add(
            CameraFile(
                name = "R0010001_360.jpg",
                fileUri = "/storage/emulated/0/DCIM/LGCAM/R0010001_360.jpg",
                sizeBytes = cachedJpeg.size.toLong(),
                dateTimeZone = "2026:12:13 12:00:00+08:00",
                width = 1024,
                height = 512,
                isProcessed = true,
            )
        )
        pool.execute {
            while (running.get()) {
                try {
                    val client = ss.accept()
                    pool.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }
        return ss.localPort
    }

    override fun close() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 5000
            val input = BufferedInputStream(sock.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev = -1
            var matched = false
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                val cur = headerBytes.toByteArray()
                val n = cur.size
                if (n >= 4 && cur[n - 4] == 13.toByte() && cur[n - 3] == 10.toByte() &&
                    cur[n - 2] == 13.toByte() && cur[n - 1] == 10.toByte()
                ) {
                    matched = true
                    break
                }
                prev = b
            }
            if (!matched && prev == -1) return
            val headerText = headerBytes.toString("UTF-8")
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty().split(" ")
            if (requestLine.size < 2) return
            val method = requestLine[0]
            val path = requestLine[1]
            var contentLength = 0
            for (line in lines.drop(1)) {
                val idx = line.indexOf(':')
                if (idx > 0 && line.substring(0, idx).trim().equals("Content-Length", ignoreCase = true)) {
                    contentLength = line.substring(idx + 1).trim().toIntOrNull() ?: 0
                }
            }
            val bodyBuf = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val r = input.read(bodyBuf, read, contentLength - read)
                if (r <= 0) break
                read += r
            }
            val bodyStr = String(bodyBuf, 0, read, Charsets.UTF_8)
            val response = route(method, path, bodyStr)
            sock.getOutputStream().apply {
                write(response)
                flush()
            }
        }
    }

    private fun route(method: String, path: String, body: String): ByteArray {
        return when {
            method == "GET" && path == "/osc/info" -> {
                val json = JSONObject()
                    .put("manufacturer", "LG Electronics (Mock)")
                    .put("model", "LG-R105")
                    .put("serialNumber", "MOCKR105001")
                    .put("firmwareVersion", "V10j-MOCK")
                    .put("api", JSONArray(listOf("/osc/info", "/osc/state", "/osc/commands/execute", "/osc/commands/status")))
                httpResponse(200, "application/json", json.toString().toByteArray(Charsets.UTF_8))
            }
            path == "/osc/state" -> {
                val elapsed = if (isRecording) ((System.currentTimeMillis() - recordStartMs) / 1000).toInt() else 0
                val latest = files.lastOrNull()?.fileUri ?: ""
                val st = JSONObject()
                    .put("batteryLevel", batteryLevel.toDouble())
                    .put("_captureStatus", if (isRecording) "shooting" else "idle")
                    .put("_recordedTime", elapsed)
                    .put("_latestFileUrl", latest)
                val wrap = JSONObject()
                    .put("fingerprint", "MOCK_${seq.get()}_${if (isRecording) "REC" else "IDLE"}")
                    .put("state", st)
                httpResponse(200, "application/json", wrap.toString().toByteArray(Charsets.UTF_8))
            }
            path == "/osc/commands/status" -> {
                val req = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
                val json = JSONObject()
                    .put("id", req.optString("id", "1"))
                    .put("state", "done")
                    .put("results", JSONObject())
                httpResponse(200, "application/json", json.toString().toByteArray(Charsets.UTF_8))
            }
            path == "/osc/commands/execute" -> handleCommand(body)
            else -> httpResponse(404, "application/json", """{"error":"not_found"}""".toByteArray(Charsets.UTF_8))
        }
    }

    private fun handleCommand(body: String): ByteArray {
        val req = runCatching { JSONObject(body) }.getOrElse { JSONObject() }
        val name = req.optString("name", "")
        val params = req.optJSONObject("parameters") ?: JSONObject()
        return when (name) {
            "camera.startSession" -> {
                sessionId = "SESS-MOCK-${seq.incrementAndGet()}"
                doneJson(name, JSONObject().put("sessionId", sessionId).put("timeout", 180))
            }
            "camera.closeSession" -> doneJson(name, JSONObject())
            "camera.getOptions" -> {
                val opts = JSONObject()
                    .put("captureMode", captureMode)
                    .put("captureModeSupport", JSONArray(listOf("image", "video")))
                    .put("_cameraId", cameraId)
                    .put("_cameraIdSupport", JSONArray(listOf("full-rear-camera", "half-rear-camera")))
                    .put("whiteBalance", whiteBalance)
                    .put("whiteBalanceSupport", JSONArray(listOf("auto", "daylight", "cloudy-daylight", "incandescent")))
                    .put("exposureCompensation", exposureComp)
                    .put("exposureProgram", 2)
                    .put("_lgISO", lgIso)
                    .put("_lgShutterSpeed", lgShutterSpeed)
                    .put("remainingVideoMinutes", 48)
                    .put("remainingSpace", 12_884_901_888L)
                    .put("sleepDelay", sleepDelaySec)
                    .put("dateTimeZone", syncedDateTimeZone)
                doneJson(name, JSONObject().put("options", opts))
            }
            "camera.setOptions" -> {
                val opts = params.optJSONObject("options") ?: JSONObject()
                if (opts.has("dateTimeZone")) syncedDateTimeZone = opts.optString("dateTimeZone")
                if (opts.has("captureMode")) captureMode = opts.optString("captureMode")
                if (opts.has("_cameraId")) cameraId = opts.optString("_cameraId")
                if (opts.has("whiteBalance")) whiteBalance = opts.optString("whiteBalance")
                if (opts.has("exposureCompensation")) exposureComp = opts.optDouble("exposureCompensation", exposureComp)
                if (opts.has("_lgISO")) lgIso = opts.optInt("_lgISO", lgIso)
                if (opts.has("_lgShutterSpeed")) lgShutterSpeed = opts.optString("_lgShutterSpeed", lgShutterSpeed)
                if (opts.has("sleepDelay")) sleepDelaySec = opts.optInt("sleepDelay", sleepDelaySec)
                doneJson(name, JSONObject())
            }
            "camera._startPreview", "camera._stopPreview" -> doneJson(name, JSONObject())
            "camera.takePicture" -> {
                if (captureMode != "image") {
                    return@handleCommand errorJson(name, "disabledCommand", "parameter is currently disabled")
                }
                val id = seq.incrementAndGet()
                val fileName = "R%07d_360.jpg".format(id)
                val uri = "/storage/emulated/0/DCIM/LGCAM/$fileName"
                files.add(
                    CameraFile(
                        name = fileName,
                        fileUri = uri,
                        sizeBytes = cachedJpeg.size.toLong(),
                        dateTimeZone = syncedDateTimeZone.ifBlank { R105Protocol.formatDateTimeZone() },
                        width = 1024,
                        height = 512,
                        isProcessed = true,
                    )
                )
                doneJson(name, JSONObject().put("fileUri", uri).put("fileUrl", uri))
            }
            "camera.startCapture" -> {
                if (captureMode != "video") {
                    return@handleCommand errorJson(name, "disabledCommand", "parameter is currently disabled")
                }
                isRecording = true
                recordStartMs = System.currentTimeMillis()
                seq.incrementAndGet()
                doneJson(name, JSONObject())
            }
            "camera.stopCapture" -> {
                isRecording = false
                val id = seq.incrementAndGet()
                val fileName = "V%07d.mp4".format(id)
                val uri = "/storage/emulated/0/DCIM/LGCAM/$fileName"
                files.add(
                    CameraFile(
                        name = fileName,
                        fileUri = uri,
                        sizeBytes = 4_200_000L,
                        dateTimeZone = syncedDateTimeZone.ifBlank { R105Protocol.formatDateTimeZone() },
                        width = 2560,
                        height = 1280,
                        isProcessed = false,
                    )
                )
                doneJson(name, JSONObject().put("fileUrls", JSONArray().put(uri)))
            }
            "camera.listFiles", "camera.listImages" -> {
                val arr = JSONArray()
                files.asReversed().forEach { f ->
                    arr.put(
                        JSONObject()
                            .put("name", f.name)
                            .put("fileUrl", f.fileUri)
                            .put("fileUri", f.fileUri)
                            .put("size", f.sizeBytes)
                            .put("dateTimeZone", f.dateTimeZone)
                            .put("width", f.width)
                            .put("height", f.height)
                            .put("isProcessed", f.isProcessed)
                    )
                }
                doneJson(name, JSONObject().put("entries", arr).put("totalEntries", files.size))
            }
            "camera.getImage" -> httpResponse(200, "image/jpeg", cachedJpeg)
            "camera.getLivePreview" -> httpResponse(200, "image/jpeg", cachedJpeg)
            "camera._getThumbnail" -> {
                val b64 = Base64.getEncoder().encodeToString(cachedJpeg)
                doneJson(name, JSONObject().put("_thumbnail", b64))
            }
            "camera.delete" -> {
                val target = params.optString("fileUri", "")
                val arr = params.optJSONArray("fileUrls")
                val toDelete = buildSet {
                    if (target.isNotBlank()) add(target)
                    if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i))
                }
                files.removeAll { it.fileUri in toDelete }
                doneJson(name, JSONObject())
            }
            else -> errorJson(name, "unknownCommand", "Mock camera does not implement $name")
        }
    }

    private fun doneJson(name: String, results: JSONObject): ByteArray {
        val obj = JSONObject()
            .put("name", name)
            .put("state", "done")
            .put("results", results)
        return httpResponse(200, "application/json", obj.toString().toByteArray(Charsets.UTF_8))
    }

    private fun errorJson(name: String, code: String, msg: String): ByteArray {
        val obj = JSONObject()
            .put("name", name)
            .put("state", "error")
            .put("error", JSONObject().put("code", code).put("message", msg))
        return httpResponse(400, "application/json", obj.toString().toByteArray(Charsets.UTF_8))
    }

    private fun httpResponse(code: Int, contentType: String, payload: ByteArray): ByteArray {
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            else -> "Not Found"
        }
        val header = "HTTP/1.1 $code $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${payload.size}\r\n" +
            "Connection: close\r\n\r\n"
        return header.toByteArray(Charsets.US_ASCII) + payload
    }

    companion object {
        /** Builds a vibrant 1024x512 equirectangular 360 test panorama with horizon grid & GPano XMP. */
        fun buildProceduralEquirectJpeg(): ByteArray {
            val w = 1024
            val h = 512
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val sky = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h * 0.52f,
                    intArrayOf(Color.rgb(16, 48, 108), Color.rgb(42, 128, 214), Color.rgb(248, 168, 92)),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h * 0.52f, sky)
            val ground = Paint().apply {
                shader = LinearGradient(
                    0f, h * 0.5f, 0f, h.toFloat(),
                    intArrayOf(Color.rgb(34, 88, 62), Color.rgb(18, 34, 28)),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, h * 0.5f, w.toFloat(), h.toFloat(), ground)
            val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 255, 255, 255)
                strokeWidth = 2f
                style = Paint.Style.STROKE
            }
            for (i in 1..7) {
                val x = w * (i / 8f)
                canvas.drawLine(x, 0f, x, h.toFloat(), grid)
            }
            canvas.drawLine(0f, h * 0.5f, w.toFloat(), h * 0.5f, grid.apply { strokeWidth = 3f; color = Color.CYAN })
            val compass = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 28f
                isFakeBoldText = true
            }
            listOf("N 0°" to 0.5f, "E 90°" to 0.75f, "W -90°" to 0.25f, "S 180°" to 0.04f).forEach { (label, frac) ->
                canvas.drawText(label, w * frac, h * 0.48f, compass)
            }
            val raw = ByteArrayOutputStream().also {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, it)
                bmp.recycle()
            }.toByteArray()
            return Jpeg360.ensureGpanoXmp(raw, w, h)
        }
    }
}
