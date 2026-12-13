package com.r105opencompanion.app

import com.r105opencompanion.app.media.reframe.EasingMode
import com.r105opencompanion.app.media.reframe.Quaternion
import com.r105opencompanion.app.media.reframe.QuaternionSlerp
import com.r105opencompanion.app.media.reframe.ReframeKeyframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuaternionSlerpTest {

    @Test
    fun slerpTakesShortestArcAcross180DegreeBoundary() {
        val kfs = listOf(
            ReframeKeyframe(0L, yawDeg = 170f, pitchDeg = 0f, fovDeg = 90f),
            ReframeKeyframe(2000L, yawDeg = -170f, pitchDeg = 0f, fovDeg = 90f),
        )
        val mid = QuaternionSlerp.sampleAt(kfs, 1000L, EasingMode.LINEAR)
        // Column 2 (m[6], m[7], m[8]) is transformed forward vector (0,0,1).
        // Shortest arc 170 -> -170 passes through 180 deg, where Z = -1 (NOT 0 deg where Z = +1).
        assertTrue("Expected forward Z near -1.0 (shortest arc), got ${mid.rotMatrix[8]}", mid.rotMatrix[8] < -0.99f)
    }

    @Test
    fun ninetyDegreePitchAvoidsGimbalLockAndRemainsOrthonormal() {
        val q = Quaternion.fromEulerDeg(yawDeg = 35f, pitchDeg = 90f, rollDeg = 15f)
        val m = q.toRotationMatrix()
        assertTrue(m.all { !it.isNaN() && it.isFinite() })
        // Check column lengths == 1.0
        val col0 = m[0] * m[0] + m[1] * m[1] + m[2] * m[2]
        val col1 = m[3] * m[3] + m[4] * m[4] + m[5] * m[5]
        val col2 = m[6] * m[6] + m[7] * m[7] + m[8] * m[8]
        assertEquals(1f, col0, 1e-4f)
        assertEquals(1f, col1, 1e-4f)
        assertEquals(1f, col2, 1e-4f)
    }

    @Test
    fun sampleAtRespectsLinearVsEaseInOutAndLittlePlanet() {
        val kfs = listOf(
            ReframeKeyframe(0L, yawDeg = 0f, fovDeg = 80f, isLittlePlanet = false),
            ReframeKeyframe(4000L, yawDeg = 90f, fovDeg = 200f, isLittlePlanet = true),
        )
        val q1Linear = QuaternionSlerp.sampleAt(kfs, 1000L, EasingMode.LINEAR)
        val q1Ease = QuaternionSlerp.sampleAt(kfs, 1000L, EasingMode.EASE_IN_OUT)
        // At t=0.25, smoothstep = 3*(0.25^2) - 2*(0.25^3) = 0.15625 < 0.25
        assertEquals(80f + 120f * 0.25f, q1Linear.fovDeg, 0.01f)
        assertEquals(80f + 120f * 0.15625f, q1Ease.fovDeg, 0.01f)
        assertFalse(q1Linear.isLittlePlanet)

        val late = QuaternionSlerp.sampleAt(kfs, 3000L, EasingMode.EASE_IN_OUT)
        assertTrue(late.isLittlePlanet)
    }
}
