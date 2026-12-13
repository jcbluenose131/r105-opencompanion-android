package com.r105opencompanion.app.media.liveview

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin 188-byte MPEG-TS demuxer for LG-R105's `camera._startPreview` UDP port 1234
 * H.264 stream (15fps, single-lens fisheye). Detects video PID via PES start code `00 00 01 Ex`
 * and emits complete Annex-B frames containing SPS/PPS/IDR/non-IDR slices.
 */
class MpegTsDemuxer {
    private var videoPid = -1
    private val pesBuffer = ByteArrayOutputStream(64 * 1024)
    private var hasSyncedPes = false

    fun feed(packetBytes: ByteArray, length: Int = packetBytes.size, onAccessUnit: (ByteArray) -> Unit) {
        var offset = 0
        // Resync on 0x47
        while (offset < length && packetBytes[offset] != 0x47.toByte()) {
            offset++
        }
        while (offset + TS_PACKET_SIZE <= length) {
            if (packetBytes[offset] != 0x47.toByte()) {
                offset++
                continue
            }
            val b1 = packetBytes[offset + 1].toInt() and 0xFF
            val b2 = packetBytes[offset + 2].toInt() and 0xFF
            val b3 = packetBytes[offset + 3].toInt() and 0xFF
            val tei = (b1 and 0x80) != 0
            val pusi = (b1 and 0x40) != 0
            val pid = ((b1 and 0x1F) shl 8) or b2
            val hasAdaptation = (b3 and 0x20) != 0
            val hasPayload = (b3 and 0x10) != 0
            if (!tei && hasPayload && pid != 0 && pid != 0x1FFF) {
                var pos = offset + 4
                if (hasAdaptation && pos < offset + TS_PACKET_SIZE) {
                    val afLen = packetBytes[pos].toInt() and 0xFF
                    pos += 1 + afLen
                }
                if (pos < offset + TS_PACKET_SIZE) {
                    handleTsPayload(pid, pusi, packetBytes, pos, offset + TS_PACKET_SIZE, onAccessUnit)
                }
            }
            offset += TS_PACKET_SIZE
        }
    }

    fun flush(onAccessUnit: (ByteArray) -> Unit) {
        if (pesBuffer.size() > 0) {
            onAccessUnit(pesBuffer.toByteArray())
            pesBuffer.reset()
        }
    }

    fun reset() {
        videoPid = -1
        hasSyncedPes = false
        pesBuffer.reset()
    }

    private fun handleTsPayload(
        pid: Int,
        pusi: Boolean,
        buf: ByteArray,
        start: Int,
        end: Int,
        onAccessUnit: (ByteArray) -> Unit,
    ) {
        if (pusi) {
            // Check MPEG PES video stream prefix: 00 00 01 (E0..EF)
            if (start + 9 <= end &&
                buf[start] == 0.toByte() &&
                buf[start + 1] == 0.toByte() &&
                buf[start + 2] == 1.toByte() &&
                (buf[start + 3].toInt() and 0xF0) == 0xE0
            ) {
                videoPid = pid
                if (hasSyncedPes && pesBuffer.size() > 0) {
                    onAccessUnit(pesBuffer.toByteArray())
                }
                pesBuffer.reset()
                hasSyncedPes = true
                val pesHeaderDataLen = buf[start + 8].toInt() and 0xFF
                val esStart = start + 9 + pesHeaderDataLen
                if (esStart < end) {
                    pesBuffer.write(buf, esStart, end - esStart)
                }
            }
            return
        }
        if (hasSyncedPes && pid == videoPid) {
            pesBuffer.write(buf, start, end - start)
        }
    }

    companion object {
        const val TS_PACKET_SIZE = 188

        /** Scans Annex-B byte stream for NAL unit types (7=SPS, 8=PPS, 5=IDR). */
        fun findNalTypes(annexB: ByteArray): List<Int> {
            val types = mutableListOf<Int>()
            var i = 0
            while (i + 4 < annexB.size) {
                if (annexB[i] == 0.toByte() && annexB[i + 1] == 0.toByte()) {
                    val scLen = when {
                        annexB[i + 2] == 1.toByte() -> 3
                        annexB[i + 2] == 0.toByte() && i + 3 < annexB.size && annexB[i + 3] == 1.toByte() -> 4
                        else -> 0
                    }
                    if (scLen > 0 && i + scLen < annexB.size) {
                        types.add(annexB[i + scLen].toInt() and 0x1F)
                        i += scLen + 1
                        continue
                    }
                }
                i++
            }
            return types
        }
    }
}
