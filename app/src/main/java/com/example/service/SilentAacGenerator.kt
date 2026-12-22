package com.example.service

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import java.io.ByteArrayOutputStream

/**
 * Generates a valid AAC-LC sequence header and silent raw frame using Android's
 * built-in AAC encoder so YouTube Live always receives an audio track even when
 * a source MP4 contains video only.
 */
object SilentAacGenerator {

    data class SilentAacData(
        val sequenceHeaderTag: ByteArray,
        val frameTag: ByteArray,
        val frameDurationMs: Long
    )

    @Volatile
    private var cached: SilentAacData? = null

    fun getOrCreate(): SilentAacData? {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val generated = generate()
            cached = generated
            return generated
        }
    }

    private fun generate(): SilentAacData? {
        val sampleRate = 44100
        val channelCount = 2
        val bitrate = 64000
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        }

        var codec: MediaCodec? = null
        return try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val silencePcm = ByteArray(1024 * channelCount * 2) // 1024 stereo 16-bit samples (~23.2ms)
            var asc: ByteArray? = null
            var rawFrame: ByteArray? = null
            var attempts = 0

            while ((asc == null || rawFrame == null) && attempts < 20) {
                attempts++
                val inIdx = codec.dequeueInputBuffer(10_000L)
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        val toWrite = minOf(silencePcm.size, inBuf.capacity())
                        inBuf.put(silencePcm, 0, toWrite)
                        codec.queueInputBuffer(inIdx, 0, toWrite, attempts * 23220L, 0)
                    } else {
                        codec.queueInputBuffer(inIdx, 0, 0, attempts * 23220L, 0)
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 20_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        val csd0 = outFmt.getByteBuffer("csd-0")
                        if (csd0 != null) {
                            val dup = csd0.duplicate()
                            dup.rewind()
                            val bytes = ByteArray(dup.remaining())
                            dup.get(bytes)
                            asc = bytes
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            val bytes = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.get(bytes)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                asc = bytes
                            } else if (rawFrame == null) {
                                rawFrame = bytes
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                }
            }

            val finalAsc = asc ?: byteArrayOf(0x12, 0x10) // AAC-LC 44.1kHz Stereo fallback
            val finalFrame = rawFrame ?: return null

            val seqOut = ByteArrayOutputStream(2 + finalAsc.size)
            seqOut.write(0xAF)
            seqOut.write(0x00)
            seqOut.write(finalAsc)

            val frameTag = FlvPacketizer.buildAacFrameTag(finalFrame, finalFrame.size) ?: return null

            SilentAacData(
                sequenceHeaderTag = seqOut.toByteArray(),
                frameTag = frameTag,
                frameDurationMs = 23L // 1024 / 44100s ~= 23.22ms
            )
        } catch (_: Exception) {
            null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
        }
    }
}
