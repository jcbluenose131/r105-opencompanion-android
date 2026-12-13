package com.r105opencompanion.app

import com.r105opencompanion.app.media.stitch.SpatialMediaV2Injector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SpatialMediaV2InjectorTest {

    private fun box(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN).putInt(total)
        System.arraycopy(type.toByteArray(Charsets.ISO_8859_1), 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }

    private fun buildSyntheticMp4(faststart: Boolean): ByteArray {
        val ftyp = box("ftyp", "isom\u0000\u0000\u0200\u0000isom".toByteArray(Charsets.ISO_8859_1))
        val mdatPayload = ByteArray(32) { it.toByte() }
        val mdat = box("mdat", mdatPayload)

        val stcoOffsetPlaceholder = if (faststart) 0 else ftyp.size + 8
        fun buildMoov(chunkOffset: Int): ByteArray {
            val hdlrPayload = ByteArray(25).apply {
                "vide".toByteArray(Charsets.ISO_8859_1).copyInto(this, 8)
            }
            val hdlr = box("hdlr", hdlrPayload)

            val avc1Payload = ByteArray(78)
            val avc1 = box("avc1", avc1Payload)
            val stsdPayload = ByteArray(8).apply {
                ByteBuffer.wrap(this).order(ByteOrder.BIG_ENDIAN).putInt(4, 1)
            } + avc1
            val stsd = box("stsd", stsdPayload)

            val stcoPayload = ByteArray(12).apply {
                val bb = ByteBuffer.wrap(this).order(ByteOrder.BIG_ENDIAN)
                bb.putInt(4, 1) // entry count
                bb.putInt(8, chunkOffset)
            }
            val stco = box("stco", stcoPayload)
            val stbl = box("stbl", stsd + stco)
            val minf = box("minf", stbl)
            val mdia = box("mdia", hdlr + minf)
            val trak = box("trak", mdia)
            return box("moov", trak)
        }

        return if (faststart) {
            val probeMoov = buildMoov(0)
            val realOffset = ftyp.size + probeMoov.size + 8
            val moov = buildMoov(realOffset)
            val out = ByteArrayOutputStream()
            out.write(ftyp)
            out.write(moov)
            out.write(mdat)
            out.toByteArray()
        } else {
            val moov = buildMoov(stcoOffsetPlaceholder)
            val out = ByteArrayOutputStream()
            out.write(ftyp)
            out.write(mdat)
            out.write(moov)
            out.toByteArray()
        }
    }

    private fun readFirstStcoOffset(mp4Bytes: ByteArray): Int {
        val moov = SpatialMediaV2Injector.parseBoxes(mp4Bytes, 0, mp4Bytes.size).first { it.type == "moov" }
        fun findStco(start: Int, end: Int): Int? {
            for (b in SpatialMediaV2Injector.parseBoxes(mp4Bytes, start, end)) {
                when (b.type) {
                    "trak", "mdia", "minf", "stbl" -> findStco(b.payloadStart, b.end)?.let { return it }
                    "stco" -> return ByteBuffer.wrap(mp4Bytes).order(ByteOrder.BIG_ENDIAN).getInt(b.payloadStart + 8)
                }
            }
            return null
        }
        return findStco(moov.payloadStart, moov.end)!!
    }

    @Test
    fun injectsV2AtomsAndLeavesStandardLayoutOffsetsUntouched() {
        val input = buildSyntheticMp4(faststart = false)
        val beforeOffset = readFirstStcoOffset(input)

        val out = SpatialMediaV2Injector.injectBytes(input, "+25.0330+121.5654/")
        assertTrue(SpatialMediaV2Injector.hasSphericalV2Atoms(out))
        val moovAscii = String(out, Charsets.ISO_8859_1)
        assertTrue(moovAscii.contains("\u00A9xyz"))
        assertTrue(moovAscii.contains("+25.0330+121.5654/"))

        val afterOffset = readFirstStcoOffset(out)
        assertEquals("Standard layout (mdat before moov) must NOT shift stco", beforeOffset, afterOffset)
    }

    @Test
    fun injectsV2AtomsAndShiftsFaststartStcoExactlyOnce() {
        val input = buildSyntheticMp4(faststart = true)
        val beforeOffset = readFirstStcoOffset(input)
        val mdatBefore = SpatialMediaV2Injector.parseBoxes(input, 0, input.size).first { it.type == "mdat" }
        assertEquals(mdatBefore.payloadStart, beforeOffset)

        val out = SpatialMediaV2Injector.injectBytes(input, null)
        assertTrue(SpatialMediaV2Injector.hasSphericalV2Atoms(out))

        val delta = out.size - input.size
        assertTrue(delta > 0)
        val afterOffset = readFirstStcoOffset(out)
        val mdatAfter = SpatialMediaV2Injector.parseBoxes(out, 0, out.size).first { it.type == "mdat" }

        assertEquals("Faststart stco must shift ONCE by exact delta", beforeOffset + delta, afterOffset)
        assertEquals("Faststart stco must still point directly to mdat payload", mdatAfter.payloadStart, afterOffset)
    }
}
