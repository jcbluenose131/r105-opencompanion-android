package com.r105opencompanion.app

import com.r105opencompanion.app.media.liveview.MpegTsDemuxer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MpegTsDemuxerTest {

    private fun tsPacket(pid: Int, pusi: Boolean, payload: ByteArray): ByteArray {
        val pkt = ByteArray(MpegTsDemuxer.TS_PACKET_SIZE) { 0xFF.toByte() }
        pkt[0] = 0x47.toByte()
        pkt[1] = (((if (pusi) 0x40 else 0x00) or ((pid shr 8) and 0x1F))).toByte()
        pkt[2] = (pid and 0xFF).toByte()
        pkt[3] = 0x10.toByte() // payload only
        val copyLen = minOf(payload.size, pkt.size - 4)
        System.arraycopy(payload, 0, pkt, 4, copyLen)
        return pkt
    }

    @Test
    fun demuxesSplitPesVideoPacketsAndDetectsSpsPpsIdr() {
        val demuxer = MpegTsDemuxer()
        val frames = mutableListOf<ByteArray>()

        // PES header (9 bytes + 0 optional bytes) + Annex-B SPS(7), PPS(8), partial IDR(5)
        val pesHeader = byteArrayOf(0x00, 0x00, 0x01, 0xE0.toByte(), 0x00, 0x00, 0x80.toByte(), 0x00, 0x00)
        val part1Es = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67.toByte(), 0x42, 0x00, 0x1E,
            0x00, 0x00, 0x00, 0x01, 0x68.toByte(), 0xCE.toByte(), 0x3C, 0x80.toByte(),
        )
        val part2Es = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x65.toByte(), 0x88.toByte(), 0x84.toByte(), 0x21,
        )

        val pkt1 = tsPacket(pid = 0x0100, pusi = true, payload = pesHeader + part1Es)
        val pkt2 = tsPacket(pid = 0x0100, pusi = false, payload = part2Es)
        // Next frame PUSI triggers callback for the first completed access unit
        val pkt3 = tsPacket(pid = 0x0100, pusi = true, payload = pesHeader + byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte()))

        demuxer.feed(pkt1 + pkt2 + pkt3) { frames.add(it) }
        demuxer.flush { frames.add(it) }

        assertEquals(2, frames.size)
        val nals0 = MpegTsDemuxer.findNalTypes(frames[0])
        assertTrue("Expected SPS(7) in $nals0", nals0.contains(7))
        assertTrue("Expected PPS(8) in $nals0", nals0.contains(8))
        assertTrue("Expected IDR(5) in $nals0", nals0.contains(5))

        val nals1 = MpegTsDemuxer.findNalTypes(frames[1])
        assertEquals(listOf(1), nals1)
    }
}
