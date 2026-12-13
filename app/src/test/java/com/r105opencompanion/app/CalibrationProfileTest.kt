package com.r105opencompanion.app

import com.r105opencompanion.app.media.stitch.CalibrationProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class CalibrationProfileTest {

    @Test
    fun defaultsMatchDesktopV120OpticalProfile() {
        val profile = CalibrationProfile()
        assertEquals(194f, profile.fovDeg, 1e-4f)
        assertEquals(14f, profile.blendWidthDeg, 1e-4f)
        assertEquals(0.4925f, profile.frontRadius, 1e-5f)
        assertEquals(0.4925f, profile.backRadius, 1e-5f)
        assertEquals(true, profile.seamExposureBlend)
    }

    @Test
    fun jsonRoundTripAndEmptyObjectFallbackUseUpdatedDefaults() {
        val custom = CalibrationProfile(
            ssidKey = "R105_TEST",
            fovDeg = 195.5f,
            frontRadius = 0.495f,
            backRadius = 0.494f,
            blendWidthDeg = 16f,
            rollDeg = 1.5f,
        )
        val parsed = CalibrationProfile.fromJson(custom.toJson())
        assertNotNull(parsed)
        assertEquals("R105_TEST", parsed!!.ssidKey)
        assertEquals(195.5f, parsed.fovDeg, 1e-4f)
        assertEquals(0.495f, parsed.frontRadius, 1e-5f)
        assertEquals(0.494f, parsed.backRadius, 1e-5f)
        assertEquals(16f, parsed.blendWidthDeg, 1e-4f)
        assertEquals(1.5f, parsed.rollDeg, 1e-4f)

        val fallback = CalibrationProfile.fromJson("{}")
        assertNotNull(fallback)
        assertEquals(194f, fallback!!.fovDeg, 1e-4f)
        assertEquals(14f, fallback.blendWidthDeg, 1e-4f)
        assertEquals(0.4925f, fallback.frontRadius, 1e-5f)
        assertEquals(0.4925f, fallback.backRadius, 1e-5f)
    }
}
