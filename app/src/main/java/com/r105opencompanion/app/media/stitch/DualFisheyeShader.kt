package com.r105opencompanion.app.media.stitch

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.Matrix
import com.r105opencompanion.app.viewer.Gl
import com.r105opencompanion.app.viewer.Mat3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Paul Bourke equidistant dual-fisheye-to-equirectangular OpenGL ES 3.0 Fragment Shaders.
 * Supports both zero-copy OES video frames (`samplerExternalOES`) and calibration 200% zoom 2D
 * bitmap previews (`sampler2D`).
 */
object DualFisheyeShader {

    fun buildProgram(externalOes: Boolean): Int {
        val header = if (externalOes) {
            "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\nprecision highp float;\nuniform samplerExternalOES uTex;"
        } else {
            "#version 300 es\nprecision highp float;\nuniform sampler2D uTex;"
        }
        val fs = """$header
uniform mat4 uStMatrix;
uniform mat3 uRotMat;
uniform vec2 uViewport;
uniform float uFovRad;
uniform vec4 uCenters;
uniform vec2 uRadii;
uniform float uBlendRad;
uniform float uSeamExp;
uniform vec4 uWindow;
out vec4 fragColor;

vec3 sampleEquidistant(vec3 dir, vec2 center, float radius, float halfOffset, out float edgeDist) {
    float th = acos(clamp(dir.z, -1.0, 1.0));
    float halfFov = max(uFovRad * 0.5, 0.1);
    float len = length(dir.xy);
    vec2 axis = len > 1e-6 ? dir.xy / len : vec2(1.0, 0.0);
    float normR = (th / halfFov) * radius;
    vec2 localUv = center + normR * axis;
    edgeDist = min(halfFov - th, min(min(localUv.x, 1.0 - localUv.x), min(localUv.y, 1.0 - localUv.y)) * halfFov);
    vec2 clampedLocal = clamp(localUv, vec2(0.002), vec2(0.998));
    vec2 atlasUv = vec2(halfOffset + clampedLocal.x * 0.5, clampedLocal.y);
    vec2 finalUv = (uStMatrix * vec4(atlasUv, 0.0, 1.0)).xy;
    return texture(uTex, finalUv).rgb;
}

void main() {
    vec2 uv = uWindow.xy + (gl_FragCoord.xy / uViewport) * uWindow.zw;
    float lon = (uv.x - 0.5) * 6.28318531;
    float lat = (uv.y - 0.5) * 3.14159265;
    vec3 world = vec3(cos(lat) * sin(lon), sin(lat), cos(lat) * cos(lon));
    vec3 d = uRotMat * world;

    float distF;
    float distB;
    vec3 colF = sampleEquidistant(d, uCenters.xy, uRadii.x, 0.0, distF);
    vec3 backDir = vec3(-d.x, d.y, -d.z);
    vec3 colB = sampleEquidistant(backDir, uCenters.zw, uRadii.y, 0.5, distB);

    vec3 outCol;
    if (distB <= 0.0) {
        outCol = distF > 0.0 ? colF : vec3(0.0);
    } else if (distF <= 0.0) {
        outCol = colB;
    } else {
        float t = clamp(0.5 + (distF - distB) / max(2.0 * uBlendRad, 0.01), 0.0, 1.0);
        if (uSeamExp > 0.5) {
            float lF = max(dot(colF, vec3(0.299, 0.587, 0.114)), 0.01);
            float lB = max(dot(colB, vec3(0.299, 0.587, 0.114)), 0.01);
            float midLum = mix(lB, lF, t);
            float gainF = clamp(midLum / lF, 0.78, 1.28);
            float gainB = clamp(midLum / lB, 0.78, 1.28);
            colF *= mix(1.0, gainF, 1.0 - abs(t - 0.5) * 2.0);
            colB *= mix(1.0, gainB, 1.0 - abs(t - 0.5) * 2.0);
        }
        outCol = mix(colB, colF, smoothstep(0.0, 1.0, t));
    }
    fragColor = vec4(clamp(outCol, 0.0, 1.0), 1.0);
}
"""
        return Gl.program(Gl.FULLSCREEN_VERTEX, fs)
    }

    fun bindUniforms(
        program: Int,
        stMatrix: FloatArray,
        profile: CalibrationProfile,
        width: Int,
        height: Int,
        window: FloatArray = floatArrayOf(0f, 0f, 1f, 1f),
    ) {
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uStMatrix"), 1, false, stMatrix, 0)
        val rot = Mat3.rotation(
            Math.toRadians(profile.yawDeg.toDouble()).toFloat(),
            Math.toRadians(profile.pitchDeg.toDouble()).toFloat(),
            Math.toRadians(profile.rollDeg.toDouble()).toFloat(),
        )
        GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(program, "uRotMat"), 1, false, rot, 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uViewport"), width.toFloat(), height.toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uFovRad"), Math.toRadians(profile.fovDeg.toDouble()).toFloat())
        GLES30.glUniform4f(GLES30.glGetUniformLocation(program, "uCenters"), profile.frontCx, profile.frontCy, profile.backCx, profile.backCy)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uRadii"), profile.frontRadius, profile.backRadius)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlendRad"), Math.toRadians(profile.blendWidthDeg.toDouble()).toFloat())
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSeamExp"), if (profile.seamExposureBlend) 1f else 0f)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(program, "uWindow"), window[0], window[1], window[2], window[3])
    }

    /**
     * Renders an offscreen 200% zoom seam preview around the 90 deg front/back boundary from any
     * decoded dual-fisheye frame so users can tune FOV & center alignment before batch stitching.
     */
    fun renderSeamPreview(dualFrame: Bitmap, profile: CalibrationProfile, outW: Int = 720, outH: Int = 360): Bitmap {
        val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "EGL init failed" }
        val cfgAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val cnt = IntArray(1)
        check(EGL14.eglChooseConfig(display, cfgAttribs, 0, cfgs, 0, 1, cnt, 0) && cnt[0] > 0)
        val ctx: EGLContext = EGL14.eglCreateContext(display, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        val surf: EGLSurface = EGL14.eglCreatePbufferSurface(display, cfgs[0], intArrayOf(EGL14.EGL_WIDTH, outW, EGL14.EGL_HEIGHT, outH, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, surf, surf, ctx))
        var prog = 0
        var tex = 0
        return try {
            prog = buildProgram(externalOes = false)
            tex = Gl.equirectTexture(dualFrame)
            val idMat = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
            GLES30.glViewport(0, 0, outW, outH)
            GLES30.glUseProgram(prog)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uTex"), 0)
            // Focus on seam around lon = +90 deg (u = 0.75) -> center window x=[0.50 .. 1.00], y=[0.25 .. 0.75] (2x zoom!)
            bindUniforms(prog, idMat, profile, outW, outH, window = floatArrayOf(0.50f, 0.25f, 0.50f, 0.50f))
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            val pixels = ByteBuffer.allocateDirect(outW * outH * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, outW, outH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixels)
            pixels.position(0)
            Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(pixels) }
        } finally {
            if (tex != 0) GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
            if (prog != 0) GLES30.glDeleteProgram(prog)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surf)
            EGL14.eglDestroyContext(display, ctx)
            EGL14.eglTerminate(display)
        }
    }
}
