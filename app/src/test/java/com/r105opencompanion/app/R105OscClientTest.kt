package com.r105opencompanion.app

import com.r105opencompanion.app.media.Jpeg360
import com.r105opencompanion.app.osc.MockR105Server
import com.r105opencompanion.app.osc.OscException
import com.r105opencompanion.app.osc.R105OscClient
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class R105OscClientTest {
    private fun syntheticJpeg(): ByteArray {
        val base = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
            0xFF.toByte(), 0xD9.toByte(),
        )
        return Jpeg360.ensureGpanoXmp(base, 1024, 512)
    }

    @Test
    fun fullOscLifecycleWorksAgainstMockServer() = runTest {
        val sample = syntheticJpeg()
        MockR105Server(sampleJpegProvider = { sample }).use { server ->
            val port = server.start()
            val client = R105OscClient(host = "127.0.0.1", port = port)

            val info = client.getInfo()
            assertEquals("LG-R105", info.model)
            assertTrue(info.apiSupported.contains("/osc/info"))

            val sid = client.startSession()
            assertTrue(sid.startsWith("SESS-MOCK-"))

            client.syncDateTimeZone(sid, "2026:12:13 16:30:00+08:00")
            assertEquals("2026:12:13 16:30:00+08:00", server.syncedDateTimeZone)

            val initialState = client.getState()
            assertFalse(initialState.isRecording)
            assertEquals(0.86f, initialState.batteryLevel ?: 0f, 0.01f)

            val takenUri = client.takePicture(sid)
            assertNotNull(takenUri)
            val downloaded = client.getImage(takenUri!!)
            assertTrue(Jpeg360.hasGpanoXmp(downloaded))

            val thumb = client.getThumbnail(takenUri)
            assertEquals(sample.size, thumb.size)

            val preview = client.getLivePreviewFrame()
            assertEquals(sample.size, preview.size)

            client.setOptions(JSONObject().put("exposureCompensation", 0.5).put("_cameraId", "half-rear-camera").put("sleepDelay", 180), sid)
            val opts = client.getOptions(sid)
            assertEquals(0.5, opts.exposureCompensation, 0.01)
            assertFalse(opts.is360Mode)
            assertTrue(opts.cameraIdSupport.contains("half-rear-camera"))
            assertEquals(180, opts.sleepDelaySec)
            assertTrue(opts.remainingVideoMinutes > 0)

            assertTrue(com.r105opencompanion.app.osc.CameraOptionsSnapshot(cameraId = "unknown").is360Mode)

            client.startPreviewUdp(sid)
            client.stopPreviewUdp(sid)

            client.setOptions(JSONObject().put("_cameraId", "full-rear-camera"), sid)
            assertTrue(client.getOptions(sid).is360Mode)

            client.setOptions(JSONObject().put("captureMode", "video"), sid)
            client.startCapture(sid)
            assertTrue(client.getState().isRecording)

            val stopped = client.stopCapture(sid)
            assertEquals(1, stopped.size)
            assertFalse(client.getState().isRecording)
            client.setOptions(JSONObject().put("captureMode", "image"), sid)

            val files = client.listFiles()
            assertTrue(files.size >= 3)

            client.deleteFile(takenUri)
            val afterDelete = client.listFiles()
            assertFalse(afterDelete.any { it.fileUri == takenUri })

            client.closeSession(sid)
        }
    }

    @Test(expected = OscException::class)
    fun unknownCommandRaisesOscException() = runTest {
        MockR105Server(sampleJpegProvider = { syntheticJpeg() }).use { server ->
            val port = server.start()
            val client = R105OscClient(host = "127.0.0.1", port = port)
            client.executeCommand("camera._nonExistent")
        }
    }
}
