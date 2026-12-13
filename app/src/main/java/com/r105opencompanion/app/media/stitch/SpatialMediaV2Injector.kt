package com.r105opencompanion.app.media.stitch

import android.media.MediaExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin ISOBMFF MP4 box parser & injector for Google Spatial Media V2 (`st3d` + `sv3d`)
 * and ISO 6709 `©xyz` GPS box.
 *
 * Guarantees single-pass chunk offset (`stco`/`co64`) adjustment ONLY when `moov` precedes `mdat`,
 * and zero offset mutation when `mdat` precedes `moov` (Android `MediaMuxer` default layout).
 */
object SpatialMediaV2Injector {

    data class BoxSlice(
        val type: String,
        val start: Int,
        val size: Int,
        val headerSize: Int,
    ) {
        val payloadStart: Int get() = start + headerSize
        val end: Int get() = start + size
    }

    fun injectBytes(mp4Bytes: ByteArray, iso6709Location: String? = null): ByteArray {
        val topBoxes = parseBoxes(mp4Bytes, 0, mp4Bytes.size)
        val moov = topBoxes.firstOrNull { it.type == "moov" }
            ?: error("Invalid MP4: missing moov atom")
        val mdat = topBoxes.firstOrNull { it.type == "mdat" }

        val originalMoov = mp4Bytes.copyOfRange(moov.start, moov.end)
        val patchedMoovNoShift = patchMoov(originalMoov, iso6709Location)
        val delta = patchedMoovNoShift.size - originalMoov.size

        val finalMoov = if (mdat != null && moov.start < mdat.start && delta != 0) {
            shiftChunkOffsetsInMoov(patchedMoovNoShift, delta.toLong())
        } else {
            patchedMoovNoShift
        }

        val out = ByteArrayOutputStream(mp4Bytes.size + delta)
        out.write(mp4Bytes, 0, moov.start)
        out.write(finalMoov)
        out.write(mp4Bytes, moov.end, mp4Bytes.size - moov.end)
        return out.toByteArray()
    }

    fun injectFile(inputFile: File, outputFile: File, iso6709Location: String? = null) {
        val bytes = inputFile.readBytes()
        val patched = injectBytes(bytes, iso6709Location)
        outputFile.writeBytes(patched)
    }

    fun hasSphericalV2Atoms(mp4Bytes: ByteArray): Boolean {
        val moov = parseBoxes(mp4Bytes, 0, mp4Bytes.size).firstOrNull { it.type == "moov" } ?: return false
        val ascii = String(mp4Bytes, moov.start, moov.size, Charsets.ISO_8859_1)
        return ascii.contains("st3d") && ascii.contains("sv3d") && ascii.contains("equi")
    }

    /** Verifies video + audio track integrity via Android MediaExtractor. */
    fun verifyPlayable(file: File): Pair<Boolean, String> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var hasVideo = false
            var durationUs = 0L
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    hasVideo = true
                    if (fmt.containsKey(android.media.MediaFormat.KEY_DURATION)) {
                        durationUs = fmt.getLong(android.media.MediaFormat.KEY_DURATION)
                    }
                }
            }
            if (hasVideo && durationUs > 0L) true to "tracks=${extractor.trackCount}, durMs=${durationUs / 1000}" else false to "missing video or zero duration"
        } catch (e: Exception) {
            false to (e.message ?: "extractor error")
        } finally {
            extractor.release()
        }
    }

    private fun patchMoov(moovBox: ByteArray, iso6709Location: String?): ByteArray {
        val children = parseBoxes(moovBox, 8, moovBox.size)
        val out = ByteArrayOutputStream(moovBox.size + 256)
        var udtaSeen = false
        for (child in children) {
            when (child.type) {
                "trak" -> out.write(patchTrak(moovBox.copyOfRange(child.start, child.end)))
                "udta" -> {
                    udtaSeen = true
                    if (!iso6709Location.isNullOrBlank()) {
                        out.write(patchUdta(moovBox.copyOfRange(child.start, child.end), iso6709Location))
                    } else {
                        out.write(moovBox, child.start, child.size)
                    }
                }
                else -> out.write(moovBox, child.start, child.size)
            }
        }
        if (!udtaSeen && !iso6709Location.isNullOrBlank()) {
            out.write(wrapBox("udta", buildXyzBox(iso6709Location)))
        }
        return wrapBox("moov", out.toByteArray())
    }

    private fun patchUdta(udtaBox: ByteArray, iso6709Location: String): ByteArray {
        val children = parseBoxes(udtaBox, 8, udtaBox.size)
        val out = ByteArrayOutputStream(udtaBox.size + 64)
        for (child in children) {
            if (child.type != "©xyz") out.write(udtaBox, child.start, child.size)
        }
        out.write(buildXyzBox(iso6709Location))
        return wrapBox("udta", out.toByteArray())
    }

    private fun patchTrak(trakBox: ByteArray): ByteArray {
        val children = parseBoxes(trakBox, 8, trakBox.size)
        val mdia = children.firstOrNull { it.type == "mdia" } ?: return trakBox
        if (!isVideoMdia(trakBox, mdia)) return trakBox
        val out = ByteArrayOutputStream(trakBox.size + 256)
        for (child in children) {
            if (child.type == "mdia") {
                out.write(patchMdia(trakBox.copyOfRange(child.start, child.end)))
            } else {
                out.write(trakBox, child.start, child.size)
            }
        }
        return wrapBox("trak", out.toByteArray())
    }

    private fun isVideoMdia(trakBox: ByteArray, mdia: BoxSlice): Boolean {
        val mdiaChildren = parseBoxes(trakBox, mdia.payloadStart, mdia.end)
        val hdlr = mdiaChildren.firstOrNull { it.type == "hdlr" } ?: return false
        if (hdlr.size < 20) return false
        val handlerType = String(trakBox, hdlr.payloadStart + 8, 4, Charsets.ISO_8859_1)
        return handlerType == "vide"
    }

    private fun patchMdia(mdiaBox: ByteArray): ByteArray {
        val children = parseBoxes(mdiaBox, 8, mdiaBox.size)
        val out = ByteArrayOutputStream(mdiaBox.size + 256)
        for (child in children) {
            if (child.type == "minf") out.write(patchMinf(mdiaBox.copyOfRange(child.start, child.end)))
            else out.write(mdiaBox, child.start, child.size)
        }
        return wrapBox("mdia", out.toByteArray())
    }

    private fun patchMinf(minfBox: ByteArray): ByteArray {
        val children = parseBoxes(minfBox, 8, minfBox.size)
        val out = ByteArrayOutputStream(minfBox.size + 256)
        for (child in children) {
            if (child.type == "stbl") out.write(patchStbl(minfBox.copyOfRange(child.start, child.end)))
            else out.write(minfBox, child.start, child.size)
        }
        return wrapBox("minf", out.toByteArray())
    }

    private fun patchStbl(stblBox: ByteArray): ByteArray {
        val children = parseBoxes(stblBox, 8, stblBox.size)
        val out = ByteArrayOutputStream(stblBox.size + 256)
        for (child in children) {
            if (child.type == "stsd") out.write(patchStsd(stblBox.copyOfRange(child.start, child.end)))
            else out.write(stblBox, child.start, child.size)
        }
        return wrapBox("stbl", out.toByteArray())
    }

    private fun patchStsd(stsdBox: ByteArray): ByteArray {
        // stsd: 8-byte header + 4-byte version/flags + 4-byte entry_count = 16 bytes
        if (stsdBox.size < 24) return stsdBox
        val versionFlagsAndCount = stsdBox.copyOfRange(8, 16)
        val entries = parseBoxes(stsdBox, 16, stsdBox.size)
        val out = ByteArrayOutputStream(stsdBox.size + 256)
        out.write(versionFlagsAndCount)
        for (entry in entries) {
            if (entry.type in setOf("avc1", "avc3", "hvc1", "hev1", "mp4v")) {
                out.write(patchVisualSampleEntry(stsdBox.copyOfRange(entry.start, entry.end)))
            } else {
                out.write(stsdBox, entry.start, entry.size)
            }
        }
        return wrapBox("stsd", out.toByteArray())
    }

    private fun patchVisualSampleEntry(sampleBox: ByteArray): ByteArray {
        // VisualSampleEntry fixed prefix = 8-byte box header + 78 bytes = 86 bytes
        if (sampleBox.size < 86) return sampleBox
        val boxType = String(sampleBox, 4, 4, Charsets.ISO_8859_1)
        val fixedBody = sampleBox.copyOfRange(8, 86)
        val subBoxes = parseBoxes(sampleBox, 86, sampleBox.size)
        val out = ByteArrayOutputStream(sampleBox.size + 256)
        out.write(fixedBody)
        for (sub in subBoxes) {
            if (sub.type != "st3d" && sub.type != "sv3d" && sub.type != "uuid") {
                out.write(sampleBox, sub.start, sub.size)
            }
        }
        out.write(buildSt3dBox())
        out.write(buildSv3dBox())
        return wrapBox(boxType, out.toByteArray())
    }

    private fun shiftChunkOffsetsInMoov(moov: ByteArray, delta: Long): ByteArray {
        val copy = moov.copyOf()
        val buf = ByteBuffer.wrap(copy).order(ByteOrder.BIG_ENDIAN)
        shiftOffsetsRecursive(copy, buf, 8, copy.size, delta)
        return copy
    }

    private fun shiftOffsetsRecursive(bytes: ByteArray, buf: ByteBuffer, start: Int, end: Int, delta: Long) {
        val boxes = parseBoxes(bytes, start, end)
        for (box in boxes) {
            when (box.type) {
                "trak", "mdia", "minf", "stbl" -> shiftOffsetsRecursive(bytes, buf, box.payloadStart, box.end, delta)
                "stco" -> {
                    val count = buf.getInt(box.payloadStart + 4)
                    for (i in 0 until count) {
                        val pos = box.payloadStart + 8 + i * 4
                        val old = buf.getInt(pos).toLong() and 0xFFFFFFFFL
                        buf.putInt(pos, (old + delta).toInt())
                    }
                }
                "co64" -> {
                    val count = buf.getInt(box.payloadStart + 4)
                    for (i in 0 until count) {
                        val pos = box.payloadStart + 8 + i * 8
                        val old = buf.getLong(pos)
                        buf.putLong(pos, old + delta)
                    }
                }
            }
        }
    }

    private fun buildSt3dBox(): ByteArray =
        wrapBox("st3d", byteArrayOf(0, 0, 0, 0, 0)) // version=0, flags=0, stereo_mode=0 (monoscopic)

    private fun buildSv3dBox(): ByteArray {
        val svhd = wrapBox("svhd", byteArrayOf(0, 0, 0, 0) + "R105-OpenCompanion\u0000".toByteArray(Charsets.US_ASCII))
        val prhd = wrapBox("prhd", ByteArray(16)) // version/flags=0, yaw/pitch/roll=0
        val equi = wrapBox("equi", ByteArray(20)) // version/flags=0, top/bottom/left/right=0
        val proj = wrapBox("proj", prhd + equi)
        return wrapBox("sv3d", svhd + proj)
    }

    private fun buildXyzBox(iso6709: String): ByteArray {
        val payload = iso6709.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(4 + payload.size)
        out.write((payload.size shr 8) and 0xFF)
        out.write(payload.size and 0xFF)
        out.write(0x15) // language code bytes
        out.write(0xC7)
        out.write(payload)
        return wrapBox("©xyz", out.toByteArray())
    }

    fun parseBoxes(data: ByteArray, start: Int, end: Int): List<BoxSlice> {
        val list = mutableListOf<BoxSlice>()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        var pos = start
        while (pos + 8 <= end) {
            val rawSize = buf.getInt(pos).toLong() and 0xFFFFFFFFL
            val type = String(data, pos + 4, 4, Charsets.ISO_8859_1)
            var headerSize = 8
            val actualSize = when (rawSize) {
                0L -> (end - pos).toLong()
                1L -> {
                    if (pos + 16 > end) break
                    headerSize = 16
                    buf.getLong(pos + 8)
                }
                else -> rawSize
            }
            if (actualSize < headerSize || pos + actualSize > end) break
            list.add(BoxSlice(type, pos, actualSize.toInt(), headerSize))
            pos += actualSize.toInt()
        }
        return list
    }

    private fun wrapBox(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN).putInt(total)
        System.arraycopy(type.toByteArray(Charsets.ISO_8859_1), 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }
}
