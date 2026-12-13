package com.r105opencompanion.app.media.video

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.r105opencompanion.app.media.stitch.AudioDownmixer
import com.r105opencompanion.app.viewer.Gl
import java.io.File
import java.nio.ByteBuffer

/**
 * Shared zero-copy hardware video pipeline used by both Phase 2 (DualFisheyeVideoStitcher)
 * and Phase 4 (VideoReframer).
 *
 * Pipeline: MediaExtractor -> MediaCodec Decoder -> SurfaceTexture (OES) -> OpenGL ES 3.0 Shader
 * -> EGLWindowSurface (with strict PTS Passthrough via EGLExt.eglPresentationTimeANDROID)
 * -> MediaCodec H.264 Encoder -> MediaMuxer (either 5.1 passthrough or Stereo AAC downmix).
 */
object EglVideoTranscoder {

    data class Config(
        val outWidth: Int,
        val outHeight: Int,
        val outBitrateBps: Int,
        val frameRate: Int = 30,
        val downmixAudioToStereo: Boolean = false,
    )

    fun transcode(
        context: Context,
        sourceUri: Uri,
        outputMp4: File,
        config: Config,
        buildProgram: () -> Int,
        drawFrame: (program: Int, stMatrix: FloatArray, ptsUs: Long, width: Int, height: Int) -> Unit,
        onProgress: (fraction: Float, speedRatio: Float) -> Unit,
        checkAbortReason: () -> String?,
    ) {
        val extractor = MediaExtractor()
        extractor.setDataSource(context, sourceUri, null)

        var videoTrackIdx = -1
        var audioTrackIdx = -1
        var videoFormat: MediaFormat? = null
        var audioFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith("video/") && videoTrackIdx < 0) {
                videoTrackIdx = i
                videoFormat = fmt
            } else if (mime.startsWith("audio/") && audioTrackIdx < 0) {
                audioTrackIdx = i
                audioFormat = fmt
            }
        }
        val vFmt = videoFormat ?: error("來源檔案不含視訊軌")
        val vMime = vFmt.getString(MediaFormat.KEY_MIME) ?: MediaFormat.MIMETYPE_VIDEO_AVC
        val durationUs = if (vFmt.containsKey(MediaFormat.KEY_DURATION)) vFmt.getLong(MediaFormat.KEY_DURATION) else 0L

        // Prepare stereo downmixed audio track up front if needed so MediaMuxer receives exact final format before start()
        var stereoAudio: AudioDownmixer.StereoAudioTrack? = null
        if (audioTrackIdx >= 0 && config.downmixAudioToStereo) {
            val audioExt = MediaExtractor()
            try {
                audioExt.setDataSource(context, sourceUri, null)
                stereoAudio = AudioDownmixer.transcodeToStereoAac(audioExt, audioTrackIdx)
            } finally {
                audioExt.release()
            }
        }

        extractor.selectTrack(videoTrackIdx)
        val encFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, config.outWidth, config.outHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, config.outBitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, config.frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val encoderSurface = encoder.createInputSurface()
        encoder.start()

        val eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val vers = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, vers, 0, vers, 1)) { "EGL init failed" }
        val cfgAttrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE,
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val nCfg = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, cfgAttrs, 0, cfgs, 0, 1, nCfg, 0) && nCfg[0] > 0) { "No recordable EGL config" }
        val eglContext: EGLContext = EGL14.eglCreateContext(
            eglDisplay, cfgs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        val eglSurface: EGLSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfgs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) { "EGL makeCurrent failed" }

        val oesTexId = Gl.createOesTexture()
        val program = buildProgram()
        val stThread = HandlerThread("r105-st-callback").apply { start() }
        val stHandler = Handler(stThread.looper)
        val frameLock = Object()
        var frameReady = false
        val surfaceTexture = SurfaceTexture(oesTexId).apply {
            setOnFrameAvailableListener({
                synchronized(frameLock) {
                    frameReady = true
                    frameLock.notifyAll()
                }
            }, stHandler)
        }
        val decoderSurface = Surface(surfaceTexture)
        val decoder = MediaCodec.createDecoderByType(vMime)
        decoder.configure(vFmt, decoderSurface, null, 0)
        decoder.start()

        val muxer = MediaMuxer(outputMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerVideoTrack = -1
        var muxerAudioTrack = -1
        var muxerStarted = false

        val decInfo = MediaCodec.BufferInfo()
        val encInfo = MediaCodec.BufferInfo()
        val stMatrix = FloatArray(16)
        var inputDone = false
        var decodeDone = false
        var encodeDone = false
        val wallStartMs = System.currentTimeMillis()
        var lastReportMs = 0L

        fun startMuxerWithFormats() {
            if (muxerStarted) return
            muxerVideoTrack = muxer.addTrack(encoder.outputFormat)
            val aFmt = stereoAudio?.format ?: audioFormat
            if (aFmt != null && audioTrackIdx >= 0) {
                muxerAudioTrack = muxer.addTrack(aFmt)
            }
            muxer.start()
            muxerStarted = true
        }

        fun drainEncoder(waitUs: Long) {
            while (true) {
                val outIdx = encoder.dequeueOutputBuffer(encInfo, waitUs)
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    break
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    startMuxerWithFormats()
                } else if (outIdx >= 0) {
                    val buf = encoder.getOutputBuffer(outIdx)!!
                    if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && muxerStarted) {
                        buf.position(encInfo.offset)
                        buf.limit(encInfo.offset + encInfo.size)
                        muxer.writeSampleData(muxerVideoTrack, buf, encInfo)
                    }
                    val eos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    encoder.releaseOutputBuffer(outIdx, false)
                    if (eos) {
                        encodeDone = true
                        break
                    }
                }
            }
        }

        try {
            while (!encodeDone) {
                checkAbortReason()?.let { reason -> error(reason) }

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, extractor.sampleFlags)
                            extractor.advance()
                        }
                    }
                }

                if (!decodeDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5000)
                    if (outIdx >= 0) {
                        val doRender = decInfo.size > 0 && (decInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        if (doRender) {
                            synchronized(frameLock) { frameReady = false }
                        }
                        decoder.releaseOutputBuffer(outIdx, doRender)
                        if (doRender) {
                            synchronized(frameLock) {
                                val deadline = System.currentTimeMillis() + 2000L
                                while (!frameReady) {
                                    val left = deadline - System.currentTimeMillis()
                                    if (left <= 0) break
                                    frameLock.wait(left)
                                }
                            }
                            surfaceTexture.updateTexImage()
                            surfaceTexture.getTransformMatrix(stMatrix)
                            GLES30.glViewport(0, 0, config.outWidth, config.outHeight)
                            GLES30.glUseProgram(program)
                            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
                            drawFrame(program, stMatrix, decInfo.presentationTimeUs, config.outWidth, config.outHeight)
                            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
                            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, decInfo.presentationTimeUs * 1000L)
                            EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastReportMs >= 250L && durationUs > 0L) {
                                lastReportMs = nowMs
                                val frac = (decInfo.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.96f)
                                val elapsedSec = maxOf((nowMs - wallStartMs) / 1000f, 0.1f)
                                val mediaSec = decInfo.presentationTimeUs / 1_000_000f
                                onProgress(frac, mediaSec / elapsedSec)
                            }
                        }
                        if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            decodeDone = true
                            encoder.signalEndOfInputStream()
                        }
                    }
                }
                drainEncoder(if (decodeDone) 10_000 else 0)
            }

            // Write audio packets cleanly after video frames finish
            if (muxerStarted && muxerAudioTrack >= 0) {
                val fixedAudio = stereoAudio
                if (fixedAudio != null) {
                    val info = MediaCodec.BufferInfo()
                    for (pkt in fixedAudio.packets) {
                        info.set(0, pkt.data.size, pkt.ptsUs, pkt.flags)
                        muxer.writeSampleData(muxerAudioTrack, ByteBuffer.wrap(pkt.data), info)
                    }
                } else if (audioTrackIdx >= 0) {
                    val audioExt = MediaExtractor()
                    try {
                        audioExt.setDataSource(context, sourceUri, null)
                        audioExt.selectTrack(audioTrackIdx)
                        val buf = ByteBuffer.allocateDirect(256 * 1024)
                        val info = MediaCodec.BufferInfo()
                        while (true) {
                            val sz = audioExt.readSampleData(buf, 0)
                            if (sz < 0) break
                            info.set(0, sz, audioExt.sampleTime.coerceAtLeast(0L), audioExt.sampleFlags)
                            muxer.writeSampleData(muxerAudioTrack, buf, info)
                            audioExt.advance()
                        }
                    } finally {
                        audioExt.release()
                    }
                }
            }
            onProgress(1f, 1f)
        } finally {
            runCatching { decoder.stop(); decoder.release() }
            runCatching { encoder.stop(); encoder.release() }
            runCatching { decoderSurface.release() }
            runCatching { surfaceTexture.release() }
            runCatching { stThread.quitSafely() }
            runCatching {
                if (muxerStarted) muxer.stop()
                muxer.release()
            }
            runCatching { extractor.release() }
            GLES30.glDeleteTextures(1, intArrayOf(oesTexId), 0)
            GLES30.glDeleteProgram(program)
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
            runCatching { encoderSurface.release() }
        }
    }
}
