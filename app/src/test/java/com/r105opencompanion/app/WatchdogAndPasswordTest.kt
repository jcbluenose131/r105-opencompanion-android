package com.r105opencompanion.app

import com.r105opencompanion.app.media.Jpeg360
import com.r105opencompanion.app.osc.R105Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class WatchdogAndPasswordTest {
    @Test
    fun defaultPasswordFollowsLgR105Rule() {
        assertEquals("00E64343", R105Protocol.computeDefaultPassword("LGR105_E64343.OSC"))
        assertEquals("0002CNDF", R105Protocol.computeDefaultPassword("\"LGR105_02CNDF.OSC\""))
        assertEquals("00123456", R105Protocol.computeDefaultPassword("LGR105_123456"))
        assertEquals("", R105Protocol.computeDefaultPassword(""))
    }

    @Test
    fun dateTimeZoneMatchesOscFormat() {
        val dt = ZonedDateTime.of(2026, 12, 13, 16, 45, 9, 0, ZoneOffset.ofHours(8))
        assertEquals("2026:12:13 16:45:09+08:00", R105Protocol.formatDateTimeZone(dt))
    }

    @Test
    fun watchdogAndLowBatteryGuardsTriggerOnlyWhenRecording() {
        assertFalse(R105Protocol.shouldTriggerWatchdog(isRecording = false, elapsedSec = 1200, limitSec = 1155))
        assertFalse(R105Protocol.shouldTriggerWatchdog(isRecording = true, elapsedSec = 1154, limitSec = 1155))
        assertTrue(R105Protocol.shouldTriggerWatchdog(isRecording = true, elapsedSec = 1155, limitSec = 1155))

        assertFalse(R105Protocol.shouldTriggerLowBatteryStop(isRecording = false, batteryLevel = 0.05f))
        assertFalse(R105Protocol.shouldTriggerLowBatteryStop(isRecording = true, batteryLevel = 0.15f))
        assertTrue(R105Protocol.shouldTriggerLowBatteryStop(isRecording = true, batteryLevel = 0.07f))
        assertTrue(R105Protocol.shouldTriggerLowBatteryStop(isRecording = true, batteryLevel = 0.04f))
    }

    @Test
    fun gpanoXmpInjectionIsIdempotentAndPreservesJpegMarkers() {
        val rawNoXmp = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x00, 0x00,
            0xFF.toByte(), 0xD9.toByte(),
        )
        assertFalse(Jpeg360.hasGpanoXmp(rawNoXmp))
        val injected = Jpeg360.ensureGpanoXmp(rawNoXmp, 5660, 2830)
        assertTrue(Jpeg360.hasGpanoXmp(injected))
        assertEquals(0xFF.toByte(), injected[0])
        assertEquals(0xD8.toByte(), injected[1])
        assertEquals(0xFF.toByte(), injected[injected.size - 2])
        assertEquals(0xD9.toByte(), injected[injected.size - 1])

        // Idempotent when already tagged
        val twice = Jpeg360.ensureGpanoXmp(injected, 5660, 2830)
        assertEquals(injected.size, twice.size)
    }
}
