package com.example.service

import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

data class AvcConfig(
    val sps: ByteArray,
    val pps: ByteArray,
    val sequenceHeaderTag: ByteArray
)

object FlvPacketizer {

    private val AAC_SAMPLE_RATES = intArrayOf(
        96000, 88200, 64000, 48000, 44100, 32000,
        24000, 22050, 16000, 12000, 11025, 8000, 7350
    )

    fun extractAvcConfig(format: MediaFormat): AvcConfig? {
        val csd0 = format.getByteBuffer("csd-0")?.toByteArray()
        val csd1 = format.getByteBuffer("csd-1")?.toByteArray()

        var sps: ByteArray? = null
        var pps: ByteArray? = null

        if (csd0 != null && csd0.isNotEmpty()) {
            val nalus = splitAnnexBNalus(csd0)
            if (nalus.isNotEmpty()) {
                for (nal in nalus) {
                    if (nal.isEmpty()) continue
                    val nalType = nal[0].toInt() and 0x1F
                    if (nalType == 7 && sps == null) sps = nal
                    if (nalType == 8 && pps == null) pps = nal
                }
            }
            if (sps == null) {
                sps = stripStartCode(csd0)
            }
        }

        if (csd1 != null && csd1.isNotEmpty()) {
            val stripped = stripStartCode(csd1)
            if (stripped.isNotEmpty()) {
                pps = stripped
            }
        }

        val finalSps = sps ?: return null
        val finalPps = pps ?: return null
        if (finalSps.size < 4 || finalPps.isEmpty()) return null

        val out = ByteArrayOutputStream(16 + finalSps.size + finalPps.size)
        // FLV Video Tag header for AVC Sequence Header
        out.write(0x17) // frameType=1 (keyframe), codecId=7 (AVC)
        out.write(0x00) // AVCPacketType=0 (AVC sequence header)
        out.write(0x00) // composition time offset (3 bytes, 0)
        out.write(0x00)
        out.write(0x00)

        // AVCDecoderConfigurationRecord (ISO/IEC 14496-15)
        out.write(0x01) // configurationVersion
        out.write(finalSps[1].toInt() and 0xFF) // AVCProfileIndication
        out.write(finalSps[2].toInt() and 0xFF) // profile_compatibility
        out.write(finalSps[3].toInt() and 0xFF) // AVCLevelIndication
        out.write(0xFF) // 6 bits reserved (111111) + lengthSizeMinusOne (11 -> 4 bytes)
        out.write(0xE1) // 3 bits reserved (111) + numOfSequenceParameterSets (1)
        out.write((finalSps.size shr 8) and 0xFF)
        out.write(finalSps.size and 0xFF)
        out.write(finalSps)
        out.write(0x01) // numOfPictureParameterSets (1)
        out.write((finalPps.size shr 8) and 0xFF)
        out.write(finalPps.size and 0xFF)
        out.write(finalPps)

        return AvcConfig(finalSps, finalPps, out.toByteArray())
    }

    fun buildAvcFrameTag(data: ByteArray, length: Int, isKeyframe: Boolean, ctsMs: Int = 0): ByteArray? {
        if (length <= 0) return null

        val avccPayload = toAvccNalUnits(data, length)
        if (avccPayload.isEmpty()) return null

        val out = ByteArrayOutputStream(5 + avccPayload.size)
        out.write(if (isKeyframe) 0x17 else 0x27) // keyframe vs inter frame, AVC
        out.write(0x01) // AVCPacketType=1 (AVC NALU)
        out.write((ctsMs shr 16) and 0xFF)
        out.write((ctsMs shr 8) and 0xFF)
        out.write(ctsMs and 0xFF)
        out.write(avccPayload)
        return out.toByteArray()
    }

    fun buildAacSequenceHeader(format: MediaFormat): ByteArray {
        val csd0 = format.getByteBuffer("csd-0")?.toByteArray()
        val asc = if (csd0 != null && csd0.size >= 2) {
            csd0
        } else {
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }
            val srIndex = AAC_SAMPLE_RATES.indexOf(sampleRate).let { if (it >= 0) it else 4 }
            val audioObjectType = 2 // AAC-LC
            val b0 = ((audioObjectType shl 3) or (srIndex shr 1)) and 0xFF
            val b1 = (((srIndex and 0x01) shl 7) or ((channels and 0x0F) shl 3)) and 0xFF
            byteArrayOf(b0.toByte(), b1.toByte())
        }

        val out = ByteArrayOutputStream(2 + asc.size)
        out.write(0xAF) // SoundFormat=10 (AAC), SoundRate=3 (44kHz), SoundSize=1 (16-bit), SoundType=1 (Stereo)
        out.write(0x00) // AACPacketType=0 (sequence header)
        out.write(asc)
        return out.toByteArray()
    }

    fun buildAacFrameTag(data: ByteArray, length: Int): ByteArray? {
        if (length <= 0) return null
        // Strip 7-byte ADTS header if present
        var offset = 0
        if (length > 7 && (data[0].toInt() and 0xFF) == 0xFF && (data[1].toInt() and 0xF0) == 0xF0) {
            val hasCrc = (data[1].toInt() and 0x01) == 0
            offset = if (hasCrc) 9 else 7
            if (offset >= length) return null
        }

        val payloadLen = length - offset
        val out = ByteArray(2 + payloadLen)
        out[0] = 0xAF.toByte()
        out[1] = 0x01.toByte() // AACPacketType=1 (raw AAC frame)
        System.arraycopy(data, offset, out, 2, payloadLen)
        return out
    }

    fun buildMetadataAmf0(
        width: Int,
        height: Int,
        fps: Double,
        videoBitrateKbps: Double,
        hasAudio: Boolean,
        audioSampleRate: Double,
        audioBitrateKbps: Double,
        stereo: Boolean
    ): ByteArray {
        val out = ByteArrayOutputStream(256)
        Amf0.writeString(out, "@setDataFrame")
        Amf0.writeString(out, "onMetaData")
        val props = linkedMapOf<String, Any>(
            "width" to width.toDouble(),
            "height" to height.toDouble(),
            "videodatarate" to videoBitrateKbps,
            "framerate" to fps,
            "videocodecid" to 7.0,
            "encoder" to "LoopStreamPro/1.0"
        )
        if (hasAudio) {
            props["audiodatarate"] = audioBitrateKbps
            props["audiosamplerate"] = audioSampleRate
            props["audiosamplesize"] = 16.0
            props["stereo"] = stereo
            props["audiocodecid"] = 10.0
        }
        Amf0.writeEcmaArray(out, props)
        return out.toByteArray()
    }

    private fun toAvccNalUnits(data: ByteArray, length: Int): ByteArray {
        val isAnnexB = hasStartCodeAt(data, 0, length) >= 0
        if (!isAnnexB) {
            // Validate if data already looks like 4-byte length-prefixed AVCC
            if (looksLikeAvcc(data, length)) {
                return data.copyOf(length)
            }
            // Otherwise check if an Annex-B start code appears after initial bytes
            val firstSc = findStartCode(data, 0, length)
            if (firstSc < 0) {
                // Single raw NALU without prefix: wrap with 4-byte length
                val wrapped = ByteArray(4 + length)
                writeInt32BE(wrapped, 0, length)
                System.arraycopy(data, 0, wrapped, 4, length)
                return wrapped
            }
        }

        val out = ByteArrayOutputStream(length + 32)
        var pos = 0
        while (pos < length) {
            val scStart = findStartCode(data, pos, length)
            if (scStart < 0) break
            val scLen = startCodeLength(data, scStart, length)
            val nalStart = scStart + scLen
            if (nalStart >= length) break
            val nextSc = findStartCode(data, nalStart, length)
            val nalEnd = if (nextSc < 0) length else nextSc
            val nalLen = nalEnd - nalStart
            if (nalLen > 0) {
                val nalType = data[nalStart].toInt() and 0x1F
                // Skip Access Unit Delimiter (type 9) to keep YouTube stream clean
                if (nalType != 9) {
                    out.write((nalLen shr 24) and 0xFF)
                    out.write((nalLen shr 16) and 0xFF)
                    out.write((nalLen shr 8) and 0xFF)
                    out.write(nalLen and 0xFF)
                    out.write(data, nalStart, nalLen)
                }
            }
            pos = nalEnd
        }
        return out.toByteArray()
    }

    private fun looksLikeAvcc(data: ByteArray, length: Int): Boolean {
        var pos = 0
        var count = 0
        while (pos + 4 <= length) {
            val nalLen = ((data[pos].toInt() and 0xFF) shl 24) or
                ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            if (nalLen <= 0 || pos + 4 + nalLen > length) {
                return false
            }
            pos += 4 + nalLen
            count++
        }
        return pos == length && count > 0
    }

    private fun splitAnnexBNalus(data: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var pos = 0
        while (pos < data.size) {
            val scStart = findStartCode(data, pos, data.size)
            if (scStart < 0) break
            val scLen = startCodeLength(data, scStart, data.size)
            val nalStart = scStart + scLen
            if (nalStart >= data.size) break
            val nextSc = findStartCode(data, nalStart, data.size)
            val nalEnd = if (nextSc < 0) data.size else nextSc
            if (nalEnd > nalStart) {
                result.add(data.copyOfRange(nalStart, nalEnd))
            }
            pos = nalEnd
        }
        return result
    }

    private fun stripStartCode(data: ByteArray): ByteArray {
        val scLen = hasStartCodeAt(data, 0, data.size)
        return if (scLen > 0) data.copyOfRange(scLen, data.size) else data
    }

    private fun hasStartCodeAt(data: ByteArray, offset: Int, limit: Int): Int {
        if (offset + 4 <= limit &&
            data[offset] == 0.toByte() &&
            data[offset + 1] == 0.toByte() &&
            data[offset + 2] == 0.toByte() &&
            data[offset + 3] == 1.toByte()
        ) return 4
        if (offset + 3 <= limit &&
            data[offset] == 0.toByte() &&
            data[offset + 1] == 0.toByte() &&
            data[offset + 2] == 1.toByte()
        ) return 3
        return -1
    }

    private fun startCodeLength(data: ByteArray, offset: Int, limit: Int): Int {
        return hasStartCodeAt(data, offset, limit).coerceAtLeast(3)
    }

    private fun findStartCode(data: ByteArray, start: Int, limit: Int): Int {
        var i = start
        while (i + 3 <= limit) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (data[i + 2] == 1.toByte()) return i
                if (i + 4 <= limit && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) return i
            }
            i++
        }
        return -1
    }

    private fun writeInt32BE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = ((value shr 24) and 0xFF).toByte()
        dst[offset + 1] = ((value shr 16) and 0xFF).toByte()
        dst[offset + 2] = ((value shr 8) and 0xFF).toByte()
        dst[offset + 3] = (value and 0xFF).toByte()
    }

    private fun ByteBuffer.toByteArray(): ByteArray {
        val dup = duplicate()
        dup.rewind()
        val bytes = ByteArray(dup.remaining())
        dup.get(bytes)
        return bytes
    }
}
