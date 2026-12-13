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
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.tan

/**
 * Interactive OpenGL ES 3.0 OES SurfaceTexture 360° Equirectangular MP4 video player.
 * Driven by Android MediaPlayer hardware decode, supporting smooth touch drag, pinch zoom,
 * and Stereographic Little Planet mode.
 */
@SuppressLint("ViewConstructor")
class Video360GlSurface(
    context: Context,
    private val onSurfaceReady: (Surface) -> Unit,
    private val onSurfaceDestroyed: () -> Unit = {},
) : GLSurfaceView(context) {

    @Volatile
    var viewState: ViewState = ViewState()
        private set

    @Volatile
    private var hasFrame = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var program = 0
    private var oesTexId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var playerSurface: Surface? = null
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
                playerSurface = surf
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
                GLES30.glClearColor(0.03f, 0.04f, 0.06f, 1f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                if (!hasFrame) return

                val v = viewState
                GLES30.glViewport(0, 0, width, height)
                GLES30.glUseProgram(program)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uPano"), 0)
                GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uStMatrix"), 1, false, stMatrix, 0)
                GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uViewport"), width.toFloat(), height.toFloat())
                GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(program, "uView"), 1, false, v.viewMatrix(), 0)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uScale"), v.scale())
                GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uProjection"), v.projection.ordinal)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }
        })
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setProjection(proj: Projection) {
        val (minFov, maxFov) = fovRange(proj)
        val defaultFov = if (proj == Projection.STEREOGRAPHIC) 210f else 90f
        val pitch = if (proj == Projection.STEREOGRAPHIC) (Math.PI / 2.2).toFloat() else 0f
        viewState = viewState.copy(
            projection = proj,
            fov = defaultFov.coerceIn(minFov, maxFov),
            pitch = pitch,
        )
        requestRender()
    }

    fun resetView() {
        viewState = ViewState()
        requestRender()
    }

    override fun onDetachedFromWindow() {
        onSurfaceDestroyed()
        releaseGlResources()
        super.onDetachedFromWindow()
    }

    private fun releaseGlResources() {
        runCatching { playerSurface?.release() }
        playerSurface = null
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
                val (min, max) = fovRange(viewState.projection)
                viewState = viewState.copy(fov = (viewState.fov / detector.scaleFactor).coerceIn(min, max))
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
                val v = viewState
                val perPx = 2f * tan(Math.toRadians(minOf(v.fov, 120f) / 2.0)).toFloat() / height.coerceAtLeast(1)
                val maxPitch = if (v.projection == Projection.STEREOGRAPHIC) (Math.PI / 2).toFloat() else Math.toRadians(89.0).toFloat()
                viewState = v.copy(
                    yaw = v.yaw + dx * perPx,
                    pitch = (v.pitch + dy * perPx).coerceIn(-maxPitch, maxPitch),
                )
                requestRender()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetView()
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
        private fun fovRange(projection: Projection): Pair<Float, Float> = when (projection) {
            Projection.RECTILINEAR -> 25f to 120f
            Projection.STEREOGRAPHIC -> 60f to 310f
        }

        private const val FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uPano;
uniform mat4 uStMatrix;
uniform vec2 uViewport;
uniform mat3 uView;
uniform float uScale;
uniform int uProjection;
out vec4 color;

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
    vec2 uv = vec2(
        fract(atan(d.x, d.z) / 6.28318531 + 0.5),
        clamp(asin(clamp(d.y, -1.0, 1.0)) / 3.14159265 + 0.5, 0.001, 0.999)
    );
    vec2 stUv = (uStMatrix * vec4(uv, 0.0, 1.0)).xy;
    color = vec4(texture(uPano, stUv).rgb, 1.0);
}
"""
    }
}
