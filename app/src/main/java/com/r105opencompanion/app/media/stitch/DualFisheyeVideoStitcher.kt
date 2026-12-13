package com.r105opencompanion.app.media.stitch

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.GLES30
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.media.MediaSaver
import com.r105opencompanion.app.media.SafMediaScanner
import com.r105opencompanion.app.media.video.EglVideoTranscoder
import com.r105opencompanion.app.osc.FileKind
import java.io.File

/**
 * Hardware-accelerated LG-R105 dual-fisheye MP4 stitcher on Android:
 * 2.5x StatFs preflight -> GPU Shader stitch (PTS Passthrough) -> Spatial Media V2 (`st3d`/`sv3d`)
 * -> MediaExtractor integrity check -> atomic MediaStore publish to `Movies/R105_360/`.
 */
object DualFisheyeVideoStitcher {

    data class StitchResult(
        val publishedUri: Uri,
        val outputName: String,
        val verifySummary: String,
    )

    fun extractFirstFrameBitmap(context: Context, sourceUri: Uri) =
        MediaMetadataRetriever().run {
            try {
                setDataSource(context, sourceUri)
                getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: getFrameAtTime(0L)
            } finally {
                runCatching { release() }
            }
        }

    fun stitch(
        context: Context,
        sourceUri: Uri,
        sourceName: String,
        sourceSizeBytes: Long,
        profile: CalibrationProfile,
        downmixToStereo: Boolean,
        iso6709Location: String? = null,
        onProgress: (Float, Float) -> Unit,
        checkAbortReason: () -> String? = { null },
    ): StitchResult {
        require(SafMediaScanner.hasRequiredSpace(context, sourceSizeBytes)) {
            val needGb = "%.1f".format((sourceSizeBytes * 2.5) / (1024.0 * 1024.0 * 1024.0))
            "手機剩餘空間不足（安全門檻需至少原檔 2.5 倍約 ${needGb} GB）"
        }

        val stem = sourceName.substringBeforeLast('.')
        val outName = "${stem}_360.mp4"
        val rawMuxed = File(context.cacheDir, "stitch_raw_${System.currentTimeMillis()}.mp4")
        val taggedMp4 = File(context.cacheDir, "stitch_sv3d_${System.currentTimeMillis()}.mp4")

        try {
            EventLog.log("開始手機端 GPU 縫合 $sourceName (FOV=${profile.fovDeg}°, stereoDownmix=$downmixToStereo)")
            EglVideoTranscoder.transcode(
                context = context,
                sourceUri = sourceUri,
                outputMp4 = rawMuxed,
                config = EglVideoTranscoder.Config(
                    outWidth = 2560,
                    outHeight = 1280,
                    outBitrateBps = 24_000_000,
                    frameRate = 30,
                    downmixAudioToStereo = downmixToStereo,
                ),
                buildProgram = { DualFisheyeShader.buildProgram(externalOes = true) },
                drawFrame = { prog, stMatrix, _, w, h ->
                    GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uTex"), 0)
                    DualFisheyeShader.bindUniforms(prog, stMatrix, profile, w, h)
                },
                onProgress = { frac, spd -> onProgress(frac * 0.9f, spd) },
                checkAbortReason = checkAbortReason,
            )

            onProgress(0.93f, 1f)
            SpatialMediaV2Injector.injectFile(rawMuxed, taggedMp4, iso6709Location)
            val (ok, summary) = SpatialMediaV2Injector.verifyPlayable(taggedMp4)
            check(ok) { "輸出檔案完整性驗證失敗：$summary" }

            onProgress(0.97f, 1f)
            val savedUri = MediaSaver.saveFile(context, outName, FileKind.VIDEO, taggedMp4, subfolder = MediaSaver.FOLDER)
            EventLog.log("GPU 360° 縫合完成：$outName ($summary) -> $savedUri")
            onProgress(1f, 1f)
            return StitchResult(savedUri, outName, summary)
        } finally {
            rawMuxed.delete()
            taggedMp4.delete()
        }
    }
}
