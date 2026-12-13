package com.r105opencompanion.app.media

import android.content.Context
import android.location.Location
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Inspects and injects Photo Sphere XMP (GPano) metadata into equirectangular JPEG images so
 * Samsung Gallery and Google Photos render R105 photos as interactive 360° panoramas, plus
 * optional phone GPS EXIF injection (LG R105 has no built-in GPS).
 */
object Jpeg360 {
    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1)

    fun hasGpanoXmp(jpegBytes: ByteArray): Boolean {
        val scanLen = minOf(jpegBytes.size, 65_536)
        val ascii = String(jpegBytes, 0, scanLen, Charsets.ISO_8859_1)
        return ascii.contains("GPano:ProjectionType") && ascii.contains("equirectangular")
    }

    /** Returns JPEG bytes guaranteed to carry valid GPano equirectangular XMP metadata. */
    fun ensureGpanoXmp(jpegBytes: ByteArray, width: Int, height: Int, software: String = "R105-OpenCompanion"): ByteArray {
        if (jpegBytes.size < 4 || jpegBytes[0] != 0xFF.toByte() || jpegBytes[1] != 0xD8.toByte()) {
            return jpegBytes
        }
        if (hasGpanoXmp(jpegBytes)) return jpegBytes
        val xmpSegment = buildXmpSegment(width, height, software)
        val out = ByteArrayOutputStream(jpegBytes.size + xmpSegment.size)
        out.write(jpegBytes, 0, 2) // SOI
        out.write(xmpSegment)
        var pos = 2
        // Skip encoder's JFIF APP0 if at start, or preserve cleanly after XMP
        while (pos + 4 <= jpegBytes.size && jpegBytes[pos] == 0xFF.toByte() && jpegBytes[pos + 1] == 0xE0.toByte()) {
            val segLen = ((jpegBytes[pos + 2].toInt() and 0xFF) shl 8) or (jpegBytes[pos + 3].toInt() and 0xFF)
            pos += 2 + segLen
        }
        if (pos < jpegBytes.size) {
            out.write(jpegBytes, pos, jpegBytes.size - pos)
        }
        return out.toByteArray()
    }

    fun applyOptionalGps(context: Context, jpegBytes: ByteArray, location: Location?): ByteArray {
        if (location == null) return jpegBytes
        val tmp = File.createTempFile("r105_gps_", ".jpg", context.cacheDir)
        return try {
            tmp.writeBytes(jpegBytes)
            val exif = ExifInterface(tmp.path)
            exif.setLatLong(location.latitude, location.longitude)
            if (location.hasAltitude()) exif.setAltitude(location.altitude)
            exif.saveAttributes()
            tmp.readBytes()
        } catch (_: Exception) {
            jpegBytes
        } finally {
            tmp.delete()
        }
    }

    fun buildXmpSegment(width: Int, height: Int, software: String = "R105-OpenCompanion"): ByteArray {
        val safeW = if (width > 0) width else 5660
        val safeH = if (height > 0) height else 2830
        val xmp = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about="" xmlns:GPano="http://ns.google.com/photos/1.0/panorama/"
   GPano:UsePanoramaViewer="True"
   GPano:ProjectionType="equirectangular"
   GPano:FullPanoWidthPixels="$safeW"
   GPano:FullPanoHeightPixels="$safeH"
   GPano:CroppedAreaImageWidthPixels="$safeW"
   GPano:CroppedAreaImageHeightPixels="$safeH"
   GPano:CroppedAreaLeftPixels="0"
   GPano:CroppedAreaTopPixels="0"
   GPano:InitialViewHeadingDegrees="0"
   GPano:InitialViewPitchDegrees="0.0"
   GPano:StitchingSoftware="$software"/>
 </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>""".toByteArray(Charsets.UTF_8)
        val length = 2 + XMP_HEADER.size + xmp.size
        return byteArrayOf(
            0xFF.toByte(),
            0xE1.toByte(),
            (length shr 8).toByte(),
            length.toByte(),
        ) + XMP_HEADER + xmp
    }
}
