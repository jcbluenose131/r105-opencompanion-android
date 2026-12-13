package com.r105opencompanion.app.media.stitch

import android.content.Context
import org.json.JSONObject

/**
 * Per-camera Paul Bourke dual-fisheye geometric & exposure calibration profile.
 * Default FOV = 194 deg, blendWidthDeg = 14 deg, radius = 0.4925 (0.5 * 0.985)
 * are calibrated against real LG-R105 dual-fisheye video/photo footage and aligned
 * with Desktop R105-Revive Studio v1.2.0.
 */
data class CalibrationProfile(
    val ssidKey: String = "default",
    val fovDeg: Float = 194f,
    val frontCx: Float = 0.5f,
    val frontCy: Float = 0.5f,
    val frontRadius: Float = 0.4925f,
    val backCx: Float = 0.5f,
    val backCy: Float = 0.5f,
    val backRadius: Float = 0.4925f,
    val blendWidthDeg: Float = 14f,
    val yawDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val seamExposureBlend: Boolean = true,
) {
    fun toJson(): String = JSONObject()
        .put("ssidKey", ssidKey)
        .put("fovDeg", fovDeg.toDouble())
        .put("frontCx", frontCx.toDouble())
        .put("frontCy", frontCy.toDouble())
        .put("frontRadius", frontRadius.toDouble())
        .put("backCx", backCx.toDouble())
        .put("backCy", backCy.toDouble())
        .put("backRadius", backRadius.toDouble())
        .put("blendWidthDeg", blendWidthDeg.toDouble())
        .put("yawDeg", yawDeg.toDouble())
        .put("pitchDeg", pitchDeg.toDouble())
        .put("rollDeg", rollDeg.toDouble())
        .put("seamExposureBlend", seamExposureBlend)
        .toString()

    companion object {
        fun fromJson(raw: String): CalibrationProfile? = runCatching {
            val o = JSONObject(raw)
            CalibrationProfile(
                ssidKey = o.optString("ssidKey", "default"),
                fovDeg = o.optDouble("fovDeg", 194.0).toFloat(),
                frontCx = o.optDouble("frontCx", 0.5).toFloat(),
                frontCy = o.optDouble("frontCy", 0.5).toFloat(),
                frontRadius = o.optDouble("frontRadius", 0.4925).toFloat(),
                backCx = o.optDouble("backCx", 0.5).toFloat(),
                backCy = o.optDouble("backCy", 0.5).toFloat(),
                backRadius = o.optDouble("backRadius", 0.4925).toFloat(),
                blendWidthDeg = o.optDouble("blendWidthDeg", 14.0).toFloat(),
                yawDeg = o.optDouble("yawDeg", 0.0).toFloat(),
                pitchDeg = o.optDouble("pitchDeg", 0.0).toFloat(),
                rollDeg = o.optDouble("rollDeg", 0.0).toFloat(),
                seamExposureBlend = o.optBoolean("seamExposureBlend", true),
            )
        }.getOrNull()
    }
}

class CalibrationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("r105_calibration", Context.MODE_PRIVATE)

    fun load(ssid: String): CalibrationProfile {
        val key = normalizeKey(ssid)
        val raw = prefs.getString(key, null) ?: return CalibrationProfile(ssidKey = key)
        return CalibrationProfile.fromJson(raw) ?: CalibrationProfile(ssidKey = key)
    }

    fun save(profile: CalibrationProfile) {
        val key = normalizeKey(profile.ssidKey)
        prefs.edit().putString(key, profile.copy(ssidKey = key).toJson()).apply()
    }

    private fun normalizeKey(ssid: String): String =
        ssid.trim().ifBlank { "default" }
}
