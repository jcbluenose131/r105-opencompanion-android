package com.r105opencompanion.app.media.stitch

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Pure PCM 5.1->Stereo 2.0 downmixer + Android MediaCodec AAC Stereo re-encoder.
 * Keeps original AAC passthrough intact when downmixing is not needed.
 */
object AudioDownmixer {
    data class EncodedPacket(
        val data: ByteArray,
        val ptsUs: Long,
        val flags: Int,
    )

    data class StereoAudioTrack(
        val format: MediaFormat,
        val packets: List<EncodedPacket>,
    )

    /**
     * Converts mono/stereo/5.1 PCM 16-bit LE samples into Stereo 16-bit LE samples
     * using ITU-R BS.775 coefficients and clipping protection.
     */
    fun downmixPcm16ToStereo(pcmBytes: ByteArray, inChannels: Int): ByteArray {
        if (inChannels <= 0) return ByteArray(0)
        if (inChannels == 2) return pcmBytes.copyOf()
        val inSamples = pcmBytes.size / (2 * inChannels)
        val inBuf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val outBytes = ByteArray(inSamples * 4)
        val outBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val invSqrt2 = 0.70710677f

        for (i in 0 until inSamples) {
            val base = i * inChannels
            val (l, r) = when (inChannels) {
                1 -> {
                    val m = inBuf.get(base).toInt()
                    m to m
                }
                else -> {
                    // Android 5.1 channel order: L(0), R(1), C(2), LFE(3), Ls(4), Rs(5)
                    val ch0 = inBuf.get(base).toFloat()
                    val ch1 = inBuf.get(base + 1).toFloat()
                    val ch2 = if (inChannels >= 3) inBuf.get(base + 2).toFloat() else 0f
                    val ch4 = if (inChannels >= 5) inBuf.get(base + 4).toFloat() else 0f
                    val ch5 = if (inChannels >= 6) inBuf.get(base + 5).toFloat() else 0f
                    val left = (ch0 + invSqrt2 * ch2 + invSqrt2 * ch4).roundToInt().coerceIn(-32768, 32767)
                    val right = (ch1 + invSqrt2 * ch2 + invSqrt2 * ch5).roundToInt().coerceIn(-32768, 32767)
                    left to right
                }
            }
            outBuf.put(l.toShort())
            outBuf.put(r.toShort())
        }
        return outBytes
    }

    /** Decodes source audio track and re-encodes to Stereo 48kHz AAC 192 kbps. */
    fun transcodeToStereoAac(extractor: MediaExtractor, audioTrackIndex: Int): StereoAudioTrack? {
        extractor.selectTrack(audioTrackIndex)
        val srcFmt = extractor.getTrackFormat(audioTrackIndex)
        val mime = srcFmt.getString(MediaFormat.KEY_MIME) ?: return null
        var inChannels = srcFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var sampleRate = srcFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)

        val decoder = MediaCodec.createDecoderByType(mime)
        decoder.configure(srcFmt, null, null, 0)
        decoder.start()

        val targetFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        encoder.configure(targetFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        encoder.start()

        val packets = mutableListOf<EncodedPacket>()
        var outFormat: MediaFormat = targetFmt
        val decInfo = MediaCodec.BufferInfo()
        val encInfo = MediaCodec.BufferInfo()
        var extractorDone = false
        var decoderDone = false
        var encoderDone = false
        var lastEncPtsUs = -1L

        try {
            while (!encoderDone) {
                if (!extractorDone) {
                    val inIdx = decoder.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            extractorDone = true
                        } else {
                            val pts = extractor.sampleTime.coerceAtLeast(0L)
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            extractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, 5000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFmt = decoder.outputFormat
                            if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                inChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                            if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                        }
                        outIdx >= 0 -> {
                            val decBuf = decoder.getOutputBuffer(outIdx)!!
                            if ((decInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && decInfo.size > 0) {
                                decBuf.position(decInfo.offset)
                                decBuf.limit(decInfo.offset + decInfo.size)
                                val pcm = ByteArray(decInfo.size)
                                decBuf.get(pcm)
                                val stereoPcm = downmixPcm16ToStereo(pcm, inChannels)
                                feedEncoderPcm(encoder, stereoPcm, decInfo.presentationTimeUs, encInfo, packets) {
                                    outFormat = encoder.outputFormat
                                }
                            }
                            val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            decoder.releaseOutputBuffer(outIdx, false)
                            if (isEos) {
                                decoderDone = true
                                val encIn = encoder.dequeueInputBuffer(10_000)
                                if (encIn >= 0) {
                                    encoder.queueInputBuffer(encIn, 0, 0, decInfo.presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                }
                            }
                        }
                    }
                }

                val encOut = encoder.dequeueOutputBuffer(encInfo, if (decoderDone) 5000 else 0)
                when {
                    encOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outFormat = encoder.outputFormat
                    }
                    encOut >= 0 -> {
                        val buf = encoder.getOutputBuffer(encOut)!!
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0) {
                            buf.position(encInfo.offset)
                            buf.limit(encInfo.offset + encInfo.size)
                            val data = ByteArray(encInfo.size)
                            buf.get(data)
                            val pts = maxOf(encInfo.presentationTimeUs, lastEncPtsUs + 1L)
                            lastEncPtsUs = pts
                            packets.add(EncodedPacket(data, pts, encInfo.flags))
                        }
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true
                        }
                        encoder.releaseOutputBuffer(encOut, false)
                    }
                }
            }
        } finally {
            runCatching { decoder.stop(); decoder.release() }
            runCatching { encoder.stop(); encoder.release() }
        }
        return StereoAudioTrack(outFormat, packets)
    }

    private fun feedEncoderPcm(
        encoder: MediaCodec,
        stereoPcm: ByteArray,
        ptsUs: Long,
        encInfo: MediaCodec.BufferInfo,
        packets: MutableList<EncodedPacket>,
        onFormat: () -> Unit,
    ) {
        var offset = 0
        while (offset < stereoPcm.size) {
            val idx = encoder.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                val buf = encoder.getInputBuffer(idx)!!
                buf.clear()
                val chunk = minOf(buf.capacity(), stereoPcm.size - offset)
                buf.put(stereoPcm, offset, chunk)
                encoder.queueInputBuffer(idx, 0, chunk, ptsUs, 0)
                offset += chunk
            }
            drainEncoderStep(encoder, encInfo, packets, onFormat)
        }
    }

    private fun drainEncoderStep(
        encoder: MediaCodec,
        encInfo: MediaCodec.BufferInfo,
        packets: MutableList<EncodedPacket>,
        onFormat: () -> Unit,
    ) {
        while (true) {
            val out = encoder.dequeueOutputBuffer(encInfo, 0)
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                onFormat()
            } else if (out >= 0) {
                val buf = encoder.getOutputBuffer(out)!!
                if ((encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0) {
                    buf.position(encInfo.offset)
                    buf.limit(encInfo.offset + encInfo.size)
                    val data = ByteArray(encInfo.size)
                    buf.get(data)
                    val last = packets.lastOrNull()?.ptsUs ?: -1L
                    packets.add(EncodedPacket(data, maxOf(encInfo.presentationTimeUs, last + 1L), encInfo.flags))
                }
                encoder.releaseOutputBuffer(out, false)
            } else {
                break
            }
        }
    }
}
