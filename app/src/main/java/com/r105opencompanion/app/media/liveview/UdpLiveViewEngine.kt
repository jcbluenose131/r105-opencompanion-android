package com.r105opencompanion.app.media.liveview

import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Network
import android.view.Surface
import com.r105opencompanion.app.EventLog
import com.r105opencompanion.app.osc.R105Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Real-time UDP port 1234 MPEG-TS H.264 receiver + MediaCodec hardware decoder for LG-R105.
 * Explicitly binds the UDP DatagramSocket to the active Wi-Fi [Network] handle (`network.bindSocket`)
 * so Android cellular 5G routing never drops preview packets.
 */
class UdpLiveViewEngine {
    private var receiveJob: Job? = null
    private var socket: DatagramSocket? = null

    @Volatile
    var lastFrameWallMs: Long = 0L
        private set

    fun start(
        scope: CoroutineScope,
        outputSurface: Surface,
        network: Network?,
        onTimeoutRestart: () -> Unit,
        onError: (String) -> Unit,
    ) {
        stop()
        val demuxer = MpegTsDemuxer()
        receiveJob = scope.launch(Dispatchers.IO) {
            var decoder: MediaCodec? = null
            var seenConfig = false
            val bufInfo = MediaCodec.BufferInfo()
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    soTimeout = 2500
                    bind(InetSocketAddress(R105Protocol.UDP_PREVIEW_PORT))
                }
                network?.let { runCatching { it.bindSocket(sock) } }
                socket = sock
                EventLog.log("UDP 1234 即時預覽接收器就緒 (networkBound=${network != null})")

                val packetBuf = ByteArray(188 * 24)
                val packet = DatagramPacket(packetBuf, packetBuf.size)
                var timeoutStreak = 0

                while (isActive) {
                    try {
                        sock.receive(packet)
                        timeoutStreak = 0
                        demuxer.feed(packet.data, packet.length) { accessUnit ->
                            val nalTypes = MpegTsDemuxer.findNalTypes(accessUnit)
                            if (decoder == null) {
                                if (nalTypes.contains(7) && nalTypes.contains(8)) {
                                    seenConfig = true
                                    decoder = createDecoder(outputSurface)
                                }
                            }
                            val activeDec = decoder
                            if (activeDec != null && (seenConfig || nalTypes.contains(5))) {
                                feedDecoder(activeDec, accessUnit, bufInfo) {
                                    lastFrameWallMs = System.currentTimeMillis()
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        timeoutStreak++
                        if (timeoutStreak == 2) {
                            EventLog.log("UDP 1234 預覽逾時，觸發自癒重啟串流")
                            demuxer.reset()
                            onTimeoutRestart()
                        }
                    }
                }
            } catch (e: Exception) {
                if (isActive) {
                    EventLog.log("UDP 1234 接收例外: ${e.message}")
                    onError(e.message ?: "UDP preview error")
                }
            } finally {
                runCatching { sock?.close() }
                socket = null
                runCatching { decoder?.stop(); decoder?.release() }
            }
        }
    }

    fun stop() {
        receiveJob?.cancel()
        receiveJob = null
        runCatching { socket?.close() }
        socket = null
    }

    private fun createDecoder(surface: Surface): MediaCodec {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 768, 768)
        return MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(fmt, surface, null, 0)
            start()
        }
    }

    private fun feedDecoder(
        decoder: MediaCodec,
        au: ByteArray,
        info: MediaCodec.BufferInfo,
        onRendered: () -> Unit,
    ) {
        val inIdx = runCatching { decoder.dequeueInputBuffer(5000) }.getOrDefault(-1)
        if (inIdx >= 0) {
            val inBuf = decoder.getInputBuffer(inIdx)
            if (inBuf != null && inBuf.capacity() >= au.size) {
                inBuf.clear()
                inBuf.put(au)
                decoder.queueInputBuffer(inIdx, 0, au.size, System.nanoTime() / 1000L, 0)
            }
        }
        while (true) {
            val outIdx = runCatching { decoder.dequeueOutputBuffer(info, 0) }.getOrDefault(-1)
            if (outIdx >= 0) {
                decoder.releaseOutputBuffer(outIdx, true)
                onRendered()
            } else {
                break
            }
        }
    }
}
