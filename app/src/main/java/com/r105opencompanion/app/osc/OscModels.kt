package com.r105opencompanion.app.osc

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

enum class FileKind { PHOTO, VIDEO, OTHER }

data class CameraInfo(
    val manufacturer: String = "LG Electronics",
    val model: String = "LG-R105",
    val serialNumber: String = "",
    val firmwareVersion: String = "",
    val apiSupported: List<String> = emptyList(),
    val apiLevel: List<Int> = listOf(1, 2),
    val rawJson: String = "",
)

data class CameraState(
    val fingerprint: String = "",
    val batteryLevel: Float? = null,
    val captureStatus: String = "idle",
    val latestFileUri: String? = null,
    val recordedTimeSec: Int = 0,
    val sessionId: String? = null,
    val rawJson: String = "",
) {
    val isRecording: Boolean
        get() = captureStatus.equals("shooting", ignoreCase = true) ||
            captureStatus.equals("recording", ignoreCase = true) ||
            captureStatus.equals("inProgress", ignoreCase = true)
}

data class CameraFile(
    val name: String,
    val fileUri: String,
    val sizeBytes: Long = 0L,
    val dateTimeZone: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val isProcessed: Boolean = false,
) {
    val kind: FileKind
        get() {
            val lower = name.lowercase()
            return when {
                lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> FileKind.PHOTO
                lower.endsWith(".mp4") || lower.endsWith(".mov") -> FileKind.VIDEO
                else -> FileKind.OTHER
            }
        }
}

data class CameraOptionsSnapshot(
    val captureMode: String = "image",
    val captureModeSupport: List<String> = listOf("image", "video"),
    val cameraId: String = "full-rear-camera",
    val cameraIdSupport: List<String> = emptyList(),
    val exposureProgram: Int = 2,
    val whiteBalance: String = "auto",
    val whiteBalanceSupport: List<String> = listOf("auto", "daylight", "cloudy-daylight", "incandescent", "fluorescent"),
    val exposureCompensation: Double = 0.0,
    val lgIso: Int = 0,
    val lgShutterSpeed: String = "0",
    val fileFormatWidth: Int = 0,
    val fileFormatHeight: Int = 0,
    val remainingVideoMinutes: Int = -1,
    val remainingSpaceBytes: Long = -1L,
    val sleepDelaySec: Int = 300,
    val dateTimeZone: String = "",
    val rawJson: String = "",
) {
    val is360Mode: Boolean
        get() = !cameraId.startsWith("half", ignoreCase = true)
}

object R105Protocol {
    const val DEFAULT_HOST = "192.168.43.1"
    const val DEFAULT_PORT = 6624
    const val UDP_PREVIEW_PORT = 1234
    const val SSID_PREFIX = "LGR105_"
    const val DEFAULT_WATCHDOG_SEC = 1155 // 19 min 15 sec (safely before 20 min hardware split/cap)
    const val LOW_BATTERY_STOP_THRESHOLD = 0.07f
    const val LARGE_WIFI_VIDEO_WARN_BYTES = 300L * 1024L * 1024L

    /** Derives default LG R105 AP password: "00" + last 6 chars before ".OSC". */
    fun computeDefaultPassword(ssid: String): String {
        val clean = ssid.trim().removeSurrounding("\"")
        val stem = if (clean.endsWith(".OSC", ignoreCase = true)) {
            clean.substring(0, clean.length - 4)
        } else {
            clean
        }
        val suffix = if (stem.length >= 6) stem.takeLast(6) else stem
        return if (suffix.isNotEmpty()) "00$suffix" else ""
    }

    /** Formats current wall clock into OSC dateTimeZone: "YYYY:MM:DD HH:MM:SS+HH:MM". */
    fun formatDateTimeZone(now: ZonedDateTime = ZonedDateTime.now()): String {
        val datePart = now.format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
        val offset = now.offset.id
        val normalizedOffset = if (offset == "Z") "+00:00" else offset
        return "$datePart$normalizedOffset"
    }

    fun shouldTriggerWatchdog(isRecording: Boolean, elapsedSec: Int, limitSec: Int): Boolean =
        isRecording && limitSec > 0 && elapsedSec >= limitSec

    fun shouldTriggerLowBatteryStop(isRecording: Boolean, batteryLevel: Float?, threshold: Float = LOW_BATTERY_STOP_THRESHOLD): Boolean =
        isRecording && batteryLevel != null && batteryLevel in 0.001f..threshold
}
