package com.r105opencompanion.app.media.reframe

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class EasingMode(val label: String) {
    EASE_IN_OUT("平滑緩動"),
    LINEAR("等速線性"),
}

enum class ReframeAspect(val label: String, val width: Int, val height: Int) {
    PORTRAIT_9_16("9:16 直式 (Reels/Shorts)", 1080, 1920),
    LANDSCAPE_16_9("16:9 橫式 (YouTube)", 1920, 1080),
    SQUARE_1_1("1:1 方形", 1080, 1080),
}

data class ReframeKeyframe(
    val timeMs: Long,
    val yawDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val fovDeg: Float = 90f,
    val isLittlePlanet: Boolean = false,
)

data class ReframePose(
    val rotMatrix: FloatArray,
    val fovDeg: Float,
    val isLittlePlanet: Boolean,
)

data class Quaternion(val w: Float, val x: Float, val y: Float, val z: Float) {
    fun normalized(): Quaternion {
        val len = sqrt(w * w + x * x + y * y + z * z)
        return if (len < 1e-6f) IDENTITY else Quaternion(w / len, x / len, y / len, z / len)
    }

    /** Returns column-major 3x3 rotation matrix matching OpenGL mat3 layout. */
    fun toRotationMatrix(): FloatArray {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        return floatArrayOf(
            1f - 2f * (yy + zz), 2f * (xy + wz), 2f * (xz - wy),
            2f * (xy - wz), 1f - 2f * (xx + zz), 2f * (yz + wx),
            2f * (xz + wy), 2f * (yz - wx), 1f - 2f * (xx + yy),
        )
    }

    companion object {
        val IDENTITY = Quaternion(1f, 0f, 0f, 0f)

        /** Yaw around Y, Pitch around X, Roll around Z (ZYX intrinsic in view space). */
        fun fromEulerDeg(yawDeg: Float, pitchDeg: Float, rollDeg: Float): Quaternion {
            val hy = Math.toRadians(yawDeg.toDouble() * 0.5)
            val hp = Math.toRadians(pitchDeg.toDouble() * 0.5)
            val hr = Math.toRadians(rollDeg.toDouble() * 0.5)
            val qy = Quaternion(cos(hy).toFloat(), 0f, sin(hy).toFloat(), 0f)
            val qx = Quaternion(cos(hp).toFloat(), sin(hp).toFloat(), 0f, 0f)
            val qz = Quaternion(cos(hr).toFloat(), 0f, 0f, sin(hr).toFloat())
            return mul(mul(qy, qx), qz).normalized()
        }

        fun mul(a: Quaternion, b: Quaternion): Quaternion = Quaternion(
            a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z,
            a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
            a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
            a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        )

        /** Shortest-arc spherical linear interpolation without gimbal lock. */
        fun slerp(a: Quaternion, bIn: Quaternion, tRaw: Float): Quaternion {
            val t = tRaw.coerceIn(0f, 1f)
            var dot = a.w * bIn.w + a.x * bIn.x + a.y * bIn.y + a.z * bIn.z
            val b = if (dot < 0f) {
                dot = -dot
                Quaternion(-bIn.w, -bIn.x, -bIn.y, -bIn.z)
            } else {
                bIn
            }
            if (dot > 0.9995f) {
                return Quaternion(
                    a.w + t * (b.w - a.w),
                    a.x + t * (b.x - a.x),
                    a.y + t * (b.y - a.y),
                    a.z + t * (b.z - a.z),
                ).normalized()
            }
            val theta0 = acos(dot.coerceIn(-1f, 1f))
            val sin0 = sin(theta0)
            val s0 = sin((1f - t) * theta0) / sin0
            val s1 = sin(t * theta0) / sin0
            return Quaternion(
                s0 * a.w + s1 * b.w,
                s0 * a.x + s1 * b.x,
                s0 * a.y + s1 * b.y,
                s0 * a.z + s1 * b.z,
            ).normalized()
        }
    }
}

object QuaternionSlerp {
    fun applyEasing(t: Float, mode: EasingMode): Float {
        val x = t.coerceIn(0f, 1f)
        return when (mode) {
            EasingMode.LINEAR -> x
            EasingMode.EASE_IN_OUT -> x * x * (3f - 2f * x)
        }
    }

    fun sampleAt(keyframes: List<ReframeKeyframe>, timeMs: Long, easing: EasingMode): ReframePose {
        if (keyframes.isEmpty()) {
            return ReframePose(Quaternion.IDENTITY.toRotationMatrix(), 90f, false)
        }
        val sorted = keyframes.sortedBy { it.timeMs }
        if (timeMs <= sorted.first().timeMs || sorted.size == 1) {
            val k = sorted.first()
            return ReframePose(Quaternion.fromEulerDeg(k.yawDeg, k.pitchDeg, k.rollDeg).toRotationMatrix(), k.fovDeg, k.isLittlePlanet)
        }
        if (timeMs >= sorted.last().timeMs) {
            val k = sorted.last()
            return ReframePose(Quaternion.fromEulerDeg(k.yawDeg, k.pitchDeg, k.rollDeg).toRotationMatrix(), k.fovDeg, k.isLittlePlanet)
        }
        val rightIdx = sorted.indexOfFirst { it.timeMs >= timeMs }.coerceAtLeast(1)
        val a = sorted[rightIdx - 1]
        val b = sorted[rightIdx]
        val span = (b.timeMs - a.timeMs).coerceAtLeast(1L).toFloat()
        val t = applyEasing((timeMs - a.timeMs) / span, easing)
        val qa = Quaternion.fromEulerDeg(a.yawDeg, a.pitchDeg, a.rollDeg)
        val qb = Quaternion.fromEulerDeg(b.yawDeg, b.pitchDeg, b.rollDeg)
        val q = Quaternion.slerp(qa, qb, t)
        val fov = a.fovDeg + (b.fovDeg - a.fovDeg) * t
        return ReframePose(q.toRotationMatrix(), fov, if (t < 0.5f) a.isLittlePlanet else b.isLittlePlanet)
    }
}
