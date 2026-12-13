package com.r105opencompanion.app.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.tan

enum class Projection { RECTILINEAR, STEREOGRAPHIC }

data class ViewState(
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val fov: Float = 90f,
    val projection: Projection = Projection.RECTILINEAR,
) {
    fun viewMatrix(): FloatArray =
        Mat3.multiply(Mat3.rotation(yaw, 0f, 0f), Mat3.rotation(0f, pitch, 0f))

    fun scale(): Float = when (projection) {
        Projection.RECTILINEAR -> tan(Math.toRadians(fov / 2.0)).toFloat()
        Projection.STEREOGRAPHIC -> tan(Math.toRadians(fov / 4.0)).toFloat()
    }
}

/**
 * Interactive 360° equirectangular panorama viewer using OpenGL ES 3.0.
 * Supports smooth touch drag, pinch-to-zoom, and Stereographic "Little Planet" mode.
 * Adapted from simoneluconi/Revive360 (GPL-3.0).
 */
@SuppressLint("ViewConstructor")
class PanoramaView(context: Context) : GLSurfaceView(context) {
    @Volatile
    private var bitmap: Bitmap? = null
    @Volatile
    private var dirtyTex = false

    @Volatile
    var viewState: ViewState = ViewState()
        private set

    private var program = 0
    private var texId = 0
    private var uViewport = 0
    private var uView = 0
    private var uScale = 0
    private var uProjection = 0
    private var uPano = 0

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setRenderer(object : Renderer {
            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                texId = 0
                program = Gl.program(Gl.FULLSCREEN_VERTEX, FRAGMENT_SHADER)
                uViewport = GLES30.glGetUniformLocation(program, "uViewport")
                uView = GLES30.glGetUniformLocation(program, "uView")
                uScale = GLES30.glGetUniformLocation(program, "uScale")
                uProjection = GLES30.glGetUniformLocation(program, "uProjection")
                uPano = GLES30.glGetUniformLocation(program, "uPano")
                dirtyTex = true
            }

            override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {}

            override fun onDrawFrame(gl: GL10?) {
                GLES30.glClearColor(0.03f, 0.04f, 0.06f, 1f)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                val bmp = bitmap ?: return
                if (dirtyTex || texId == 0) {
                    if (texId != 0) GLES30.glDeleteTextures(1, intArrayOf(texId), 0)
                    texId = Gl.equirectTexture(bmp)
                    dirtyTex = false
                }
                val v = viewState
                GLES30.glViewport(0, 0, width, height)
                GLES30.glUseProgram(program)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
                GLES30.glUniform1i(uPano, 0)
                GLES30.glUniform2f(uViewport, width.toFloat(), height.toFloat())
                GLES30.glUniformMatrix3fv(uView, 1, false, v.viewMatrix(), 0)
                GLES30.glUniform1f(uScale, v.scale())
                GLES30.glUniform1i(uProjection, v.projection.ordinal)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            }
        })
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun showBitmap(bmp: Bitmap?) {
        bitmap = bmp
        dirtyTex = true
        requestRender()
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
precision highp float;
uniform sampler2D uPano;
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
    vec2 uv = vec2(atan(d.x, d.z) / 6.28318531 + 0.5, 0.5 - asin(clamp(d.y, -1.0, 1.0)) / 3.14159265);
    vec2 dx = dFdx(uv);
    vec2 dy = dFdy(uv);
    dx.x -= round(dx.x);
    dy.x -= round(dy.x);
    color = vec4(textureGrad(uPano, uv, dx, dy).rgb, 1.0);
}
"""
    }
}
