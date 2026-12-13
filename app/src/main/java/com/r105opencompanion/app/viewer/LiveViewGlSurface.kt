package com.r105opencompanion.app.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import com.r105opencompanion.app.media.stitch.CalibrationProfile
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.tan

enum class LiveViewProjection(val label: String) {
    SPHERE_360("360° 球面"),
    LITTLE_PLANET("小行星"),
    DUAL_FISHEYE("雙魚眼原圖"),
}

/**
 * Hardware-accelerated OpenGL ES 3.0 OES SurfaceTexture viewer for LG-R105 UDP port 1234 live view.
 * Directly maps decoded dual-fisheye H.264 frames onto a draggable 360° sphere, Little Planet,
 * or raw dual-fisheye monitor with zero CPU copies.
 */
@SuppressLint("ViewConstructor")
class LiveViewGlSurface(
    context: Context,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceDestroyed: () -> Unit = {},
) : GLSurfaceView(context) {

    @Volatile
    var calibration: CalibrationProfile = CalibrationProfile()
        set(value) {
            field = value
            requestRender()
        }

    @Volatile
    var liveProjection: LiveViewProjection = LiveViewProjection.SPHERE_360
        set(value) {
            val maxFov = if (value == LiveViewProjection.LITTLE_PLANET) 280f else 120f
            val defFov = if (value == LiveViewProjection.LITTLE_PLANET) 200f else 92f
            val defPitch = if (value == LiveViewProjection.LITTLE_PLANET) (Math.PI / 2.2).toFloat() else 0f
            field = value
            viewState = viewState.copy(
                fov = defFov.coerceAtMost(maxFov),
                pitch = defPitch,
                projection = if (value == LiveViewProjection.LITTLE_PLANET) Projection.STEREOGRAPHIC else Projection.RECTILINEAR,
            )
            requestRender()
        }

    @Volatile
    var showSeamGuide: Boolean = false
        set(value) {
            field = value
            requestRender()
        }

    @Volatile
    private var viewState = ViewState()

    @Volatile
    private var hasFrame = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var oesTexId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var codecSurface: Surface? = null
    private var program = 0
    private val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(object : Renderer {
            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                releaseGlResources()
                program = Gl.program(Gl.FULLSCREEN_VERTEX, FRAGMENT_SHADER)
                oesTexId = Gl.createOesTexture()
                val st = SurfaceTexture(oesTexId).apply {
                    setOnFrameAvailableListener {
                        hasFrame = true
                        requestRender()
                    }
                }
                val surf = Surface(st)
                surfaceTexture = st
                codecSurface = surf
                hasFrame = false
                mainHandler.post { onSurfaceReady(surf) }
            }

            override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {}

            override fun onDrawFrame(gl: GL10?) {
                val st = surfaceTexture ?: return
                if (hasFrame) {
                    runCatching {
                        st.updateTexImage()
                        st.getTransformMatrix(stMatrix)
                    }
                }
                GLES30.glClearColor(0.03f, 0.05f, 0.08f, 1f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                if (!hasFrame) return

                val projMode = when (liveProjection) {
                    LiveViewProjection.SPHERE_360 -> 0
                    LiveViewProjection.LITTLE_PLANET -> 1
                    LiveViewProjection.DUAL_FISHEYE -> 2
                }
                val v = viewState
                val prof = calibration
                val rotModel = Mat3.rotation(
                    Math.toRadians(prof.yawDeg.toDouble()).toFloat(),
                    Math.toRadians(prof.pitchDeg.toDouble()).toFloat(),
                    Math.toRadians(prof.rollDeg.toDouble()).toFloat(),
                )

                GLES30.glViewport(0, 0, width, height)
                GLES30.glUseProgram(program)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uTex"), 0)
                GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uStMatrix"), 1, false, stMatrix, 0)
                GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uViewport"), width.toFloat(), height.toFloat())
                GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(program, "uView"), 1, false, v.viewMatrix(), 0)
                GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(program, "uRotMat"), 1, false, rotModel, 0)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uScale"), v.scale())
                GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uMode"), projMode)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uFovRad"), Math.toRadians(prof.fovDeg.toDouble()).toFloat())
                GLES30.glUniform4f(GLES30.glGetUniformLocation(program, "uCenters"), prof.frontCx, prof.frontCy, prof.backCx, prof.backCy)
                GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uRadii"), prof.frontRadius, prof.backRadius)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlendRad"), Math.toRadians(prof.blendWidthDeg.toDouble()).toFloat())
                GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSeamGuide"), if (showSeamGuide) 1f else 0f)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }
        })
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onDetachedFromWindow() {
        onSurfaceDestroyed()
        releaseGlResources()
        super.onDetachedFromWindow()
    }

    private fun releaseGlResources() {
        runCatching { codecSurface?.release() }
        codecSurface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
        if (oesTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesTexId), 0)
            oesTexId = 0
        }
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val (minFov, maxFov) = if (liveProjection == LiveViewProjection.LITTLE_PLANET) 60f to 300f else 25f to 120f
                viewState = viewState.copy(fov = (viewState.fov / detector.scaleFactor).coerceIn(minFov, maxFov))
                requestRender()
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (liveProjection == LiveViewProjection.DUAL_FISHEYE) return false
                val v = viewState
                val perPx = 2f * tan(Math.toRadians(minOf(v.fov, 120f) / 2.0)).toFloat() / height.coerceAtLeast(1)
                val maxPitch = if (liveProjection == LiveViewProjection.LITTLE_PLANET) (Math.PI / 2).toFloat() else Math.toRadians(89.0).toFloat()
                viewState = v.copy(
                    yaw = v.yaw + dx * perPx,
                    pitch = (v.pitch + dy * perPx).coerceIn(-maxPitch, maxPitch),
                )
                requestRender()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                viewState = ViewState()
                requestRender()
                return true
            }
        },
    )

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) gestureDetector.onTouchEvent(event)
        return true
    }

    companion object {
        private const val FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
uniform mat4 uStMatrix;
uniform vec2 uViewport;
uniform mat3 uView;
uniform mat3 uRotMat;
uniform float uScale;
uniform int uMode;
uniform float uFovRad;
uniform vec4 uCenters;
uniform vec2 uRadii;
uniform float uBlendRad;
uniform float uSeamGuide;
out vec4 color;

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

vec3 viewRay() {
    vec2 l = gl_FragCoord.xy / uViewport * 2.0 - 1.0;
    float aspect = uViewport.x / max(uViewport.y, 1.0);
    vec2 p = vec2(l.x * aspect, l.y) * uScale;
    vec3 r;
    if (uMode == 1) {
        float q = dot(p, p);
        r = vec3(2.0 * p, 1.0 - q) / (1.0 + q);
    } else {
        r = normalize(vec3(p, 1.0));
    }
    return uView * r;
}

void main() {
    if (uMode == 2) {
        vec2 rawUv = gl_FragCoord.xy / uViewport;
        vec2 stUv = (uStMatrix * vec4(rawUv, 0.0, 1.0)).xy;
        vec3 rgb = texture(uTex, stUv).rgb;
        if (uSeamGuide > 0.5 && (abs(rawUv.x - 0.5) < 0.004 || abs(rawUv.y - 0.5) < 0.004)) {
            rgb = mix(rgb, vec3(0.1, 0.85, 0.95), 0.75);
        }
        color = vec4(rgb, 1.0);
        return;
    }

    vec3 world = viewRay();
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
        outCol = mix(colB, colF, smoothstep(0.0, 1.0, t));
        if (uSeamGuide > 0.5 && abs(distF - distB) < 0.015) {
            outCol = mix(outCol, vec3(1.0, 0.75, 0.15), 0.65);
        }
    }
    color = vec4(clamp(outCol, 0.0, 1.0), 1.0);
}
"""
    }
}
