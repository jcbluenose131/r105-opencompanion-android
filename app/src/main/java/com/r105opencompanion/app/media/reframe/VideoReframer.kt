package com.r105opencompanion.app.media.reframe

import android.content.Context
import android.net.Uri
import android.opengl.GLES30
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.media.MediaSaver
import com.r105opencompanion.app.media.stitch.SpatialMediaV2Injector
import com.r105opencompanion.app.media.video.EglVideoTranscoder
import com.r105opencompanion.app.osc.FileKind
import com.r105opencompanion.app.viewer.Gl
import java.io.File
import kotlin.math.tan

/**
 * Hardware-accelerated 360-to-flat (16:9 / 9:16 / 1:1) video reframing engine driven by
 * Quaternion SLERP keyframes and automatic 5.1->Stereo 2.0 AAC 48kHz downmix.
 */
object VideoReframer {

    data class ReframeResult(
        val publishedUri: Uri,
        val outputName: String,
    )

    fun export(
        context: Context,
        sourceUri: Uri,
        sourceName: String,
        aspect: ReframeAspect,
        keyframes: List<ReframeKeyframe>,
        easing: EasingMode,
        onProgress: (Float, Float) -> Unit,
        checkAbortReason: () -> String? = { null },
    ): ReframeResult {
        val stem = sourceName.substringBeforeLast('.')
        val tag = when (aspect) {
            ReframeAspect.PORTRAIT_9_16 -> "9x16"
            ReframeAspect.LANDSCAPE_16_9 -> "16x9"
            ReframeAspect.SQUARE_1_1 -> "1x1"
        }
        val outName = "${stem}_reframe_${tag}.mp4"
        val tmpMp4 = File(context.cacheDir, "reframe_${System.currentTimeMillis()}.mp4")
        val bitrate = if (aspect == ReframeAspect.SQUARE_1_1) 14_000_000 else 18_000_000

        try {
            EventLog.log("開始 Reframe 匯出 $outName (${aspect.width}x${aspect.height}, Stereo AAC)")
            EglVideoTranscoder.transcode(
                context = context,
                sourceUri = sourceUri,
                outputMp4 = tmpMp4,
                config = EglVideoTranscoder.Config(
                    outWidth = aspect.width,
                    outHeight = aspect.height,
                    outBitrateBps = bitrate,
                    frameRate = 30,
                    downmixAudioToStereo = true,
                ),
                buildProgram = { buildShader() },
                drawFrame = { prog, stMatrix, ptsUs, w, h ->
                    val pose = QuaternionSlerp.sampleAt(keyframes, ptsUs / 1000L, easing)
                    val scale = if (pose.isLittlePlanet) {
                        tan(Math.toRadians(pose.fovDeg / 4.0)).toFloat()
                    } else {
                        tan(Math.toRadians(pose.fovDeg / 2.0)).toFloat()
                    }
                    GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uTex"), 0)
                    GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(prog, "uStMatrix"), 1, false, stMatrix, 0)
                    GLES30.glUniform2f(GLES30.glGetUniformLocation(prog, "uViewport"), w.toFloat(), h.toFloat())
                    GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(prog, "uView"), 1, false, pose.rotMatrix, 0)
                    GLES30.glUniform1f(GLES30.glGetUniformLocation(prog, "uScale"), scale)
                    GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uProjection"), if (pose.isLittlePlanet) 1 else 0)
                },
                onProgress = onProgress,
                checkAbortReason = checkAbortReason,
            )

            val (ok, summary) = SpatialMediaV2Injector.verifyPlayable(tmpMp4)
            check(ok) { "Reframe 匯出驗證失敗：$summary" }
            val savedUri = MediaSaver.saveFile(context, outName, FileKind.VIDEO, tmpMp4, subfolder = MediaSaver.REFRAME_FOLDER)
            EventLog.log("Reframe 匯出完成：$outName ($summary) -> $savedUri")
            return ReframeResult(savedUri, outName)
        } finally {
            tmpMp4.delete()
        }
    }

    private fun buildShader(): Int {
        val fs = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
uniform mat4 uStMatrix;
uniform vec2 uViewport;
uniform mat3 uView;
uniform float uScale;
uniform int uProjection;
out vec4 fragColor;

vec3 viewRay() {
    vec2 l = gl_FragCoord.xy / uViewport * 2.0 - 1.0;
    float aspect = uViewport.x / max(uViewport.y, 1.0);
    vec2 p = vec2(l.x * aspect, l.y) * uScale;
    vec3 r;
    if (uProjection == 1) {
        float q = dot(p, p);
        r = vec3(2.0 * p, 1.0 - q) / (1.0 + q);
    } else {
        r = normalize(vec3(p, 1.0));
    }
    return uView * r;
}

void main() {
    vec3 d = viewRay();
    // Standard equirectangular u=[0..1], v=[0=bottom..1=top], transformed via uStMatrix
    vec2 uv = vec2(
        fract(atan(d.x, d.z) / 6.28318531 + 0.5),
        clamp(asin(clamp(d.y, -1.0, 1.0)) / 3.14159265 + 0.5, 0.001, 0.999)
    );
    vec2 finalUv = (uStMatrix * vec4(uv, 0.0, 1.0)).xy;
    fragColor = vec4(texture(uTex, finalUv).rgb, 1.0);
}
"""
        return Gl.program(Gl.FULLSCREEN_VERTEX, fs)
    }
}
