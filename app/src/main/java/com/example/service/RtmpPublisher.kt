package com.example.service

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

data class RtmpEndpoint(
    val useTls: Boolean,
    val host: String,
    val port: Int,
    val app: String,
    val tcUrl: String,
    val streamKey: String
)

object Amf0 {
    private const val TYPE_NUMBER = 0x00
    private const val TYPE_BOOLEAN = 0x01
    private const val TYPE_STRING = 0x02
    private const val TYPE_OBJECT = 0x03
    private const val TYPE_NULL = 0x05
    private const val TYPE_UNDEFINED = 0x06
    private const val TYPE_ECMA_ARRAY = 0x08
    private const val TYPE_OBJECT_END = 0x09

    fun writeNumber(out: OutputStream, value: Double) {
        out.write(TYPE_NUMBER)
        val bits = java.lang.Double.doubleToRawLongBits(value)
        for (shift in 56 downTo 0 step 8) {
            out.write(((bits shr shift) and 0xFF).toInt())
        }
    }

    fun writeBoolean(out: OutputStream, value: Boolean) {
        out.write(TYPE_BOOLEAN)
        out.write(if (value) 1 else 0)
    }

    fun writeString(out: OutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        out.write(TYPE_STRING)
        out.write((bytes.size shr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    fun writeNull(out: OutputStream) {
        out.write(TYPE_NULL)
    }

    fun writeObject(out: OutputStream, map: Map<String, Any?>) {
        out.write(TYPE_OBJECT)
        writeProperties(out, map)
    }

    fun writeEcmaArray(out: OutputStream, map: Map<String, Any?>) {
        out.write(TYPE_ECMA_ARRAY)
        val count = map.size
        out.write((count shr 24) and 0xFF)
        out.write((count shr 16) and 0xFF)
        out.write((count shr 8) and 0xFF)
        out.write(count and 0xFF)
        writeProperties(out, map)
    }

    private fun writeProperties(out: OutputStream, map: Map<String, Any?>) {
        for ((k, v) in map) {
            val keyBytes = k.toByteArray(Charsets.UTF_8)
            out.write((keyBytes.size shr 8) and 0xFF)
            out.write(keyBytes.size and 0xFF)
            out.write(keyBytes)
            when (v) {
                null -> writeNull(out)
                is String -> writeString(out, v)
                is Double -> writeNumber(out, v)
                is Number -> writeNumber(out, v.toDouble())
                is Boolean -> writeBoolean(out, v)
                else -> writeString(out, v.toString())
            }
        }
        out.write(0x00)
        out.write(0x00)
        out.write(TYPE_OBJECT_END)
    }

    fun decodeAll(bytes: ByteArray): List<Any?> {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val items = mutableListOf<Any?>()
        while (input.available() > 0) {
            items.add(readValue(input))
        }
        return items
    }

    private fun readValue(input: DataInputStream): Any? {
        if (input.available() <= 0) return null
        return when (input.readUnsignedByte()) {
            TYPE_NUMBER -> {
                val bits = input.readLong()
                java.lang.Double.longBitsToDouble(bits)
            }
            TYPE_BOOLEAN -> input.readUnsignedByte() != 0
            TYPE_STRING -> readShortString(input)
            TYPE_OBJECT -> readObject(input)
            TYPE_NULL, TYPE_UNDEFINED, 0x0D -> null // 0x0D = unsupported
            0x07 -> { // reference
                input.readUnsignedShort()
                null
            }
            TYPE_ECMA_ARRAY -> {
                input.readInt() // approximate count
                readObject(input)
            }
            0x0A -> { // strict array
                val count = input.readInt()
                val arr = mutableListOf<Any?>()
                repeat(count.coerceAtLeast(0)) {
                    arr.add(readValue(input))
                }
                arr
            }
            0x0B -> { // date (8-byte ms + 2-byte timezone)
                val millis = java.lang.Double.longBitsToDouble(input.readLong())
                input.readShort()
                millis
            }
            0x0C -> { // long string (4-byte length)
                val len = input.readInt()
                if (len <= 0 || len > input.available()) return ""
                val buf = ByteArray(len)
                input.readFully(buf)
                String(buf, Charsets.UTF_8)
            }
            else -> null
        }
    }

    private fun readShortString(input: DataInputStream): String {
        val len = input.readUnsignedShort()
        val buf = ByteArray(len)
        input.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }

    private fun readObject(input: DataInputStream): Map<String, Any?> {
        val map = linkedMapOf<String, Any?>()
        while (input.available() > 0) {
            val keyLen = input.readUnsignedShort()
            if (keyLen == 0) {
                val endMarker = input.readUnsignedByte()
                if (endMarker == TYPE_OBJECT_END) break
            }
            val keyBuf = ByteArray(keyLen)
            input.readFully(keyBuf)
            val key = String(keyBuf, Charsets.UTF_8)
            map[key] = readValue(input)
        }
        return map
    }
}

class RtmpPublisher(
    private val onLog: (String) -> Unit
) {
    companion object {
        private const val OUT_CHUNK_SIZE = 4096
        private const val HANDSHAKE_SIZE = 1536

        private const val MSG_SET_CHUNK_SIZE = 1
        private const val MSG_ABORT = 2
        private const val MSG_ACK = 3
        private const val MSG_USER_CONTROL = 4
        private const val MSG_WINDOW_ACK_SIZE = 5
        private const val MSG_SET_PEER_BANDWIDTH = 6
        private const val MSG_AUDIO = 8
        private const val MSG_VIDEO = 9
        private const val MSG_DATA_AMF0 = 18
        private const val MSG_COMMAND_AMF0 = 20

        private const val CSID_PROTOCOL = 2
        private const val CSID_COMMAND = 3
        private const val CSID_DATA = 4
        private const val CSID_AUDIO = 6
        private const val CSID_VIDEO = 7
        private const val CSID_STREAM_COMMAND = 8

        fun parseEndpoint(rawUrl: String, rawStreamKey: String): RtmpEndpoint {
            val trimmedUrl = rawUrl.trim().trimEnd('/')
            val trimmedKey = rawStreamKey.trim()
            val useTls = trimmedUrl.startsWith("rtmps://", ignoreCase = true)
            val withoutScheme = trimmedUrl.substringAfter("://", trimmedUrl)
            val hostPort = withoutScheme.substringBefore("/")
            var host = hostPort.substringBefore(":").ifBlank {
                if (useTls) "a.rtmps.youtube.com" else "a.rtmp.youtube.com"
            }
            // Auto-fix common mismatch where rtmps:// is paired with plain rtmp hostname
            if (useTls && host.equals("a.rtmp.youtube.com", ignoreCase = true)) {
                host = "a.rtmps.youtube.com"
            }
            val parsedPort = hostPort.substringAfter(":", "").toIntOrNull()
            val port = parsedPort ?: if (useTls) 443 else 1935
            val pathPart = withoutScheme.substringAfter("/", "live2").trim('/')
            val app = pathPart.substringBefore("/").ifBlank { "live2" }
            val scheme = if (useTls) "rtmps" else "rtmp"
            val tcUrl = "$scheme://$host:$port/$app"
            return RtmpEndpoint(
                useTls = useTls,
                host = host,
                port = port,
                app = app,
                tcUrl = tcUrl,
                streamKey = trimmedKey
            )
        }
    }

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: BufferedOutputStream? = null
    private val writeMutex = Mutex()
    private val running = AtomicBoolean(false)
    private var readerJob: Job? = null

    private var inChunkSize = 128
    private var windowAckSize = 2500000L
    private var totalBytesRead = 0L
    private var lastAckSent = 0L
    private var publishStreamId = 1

    private val bytesWrittenCounter = AtomicLong(0L)
    val totalBytesWritten: Long
        get() = bytesWrittenCounter.get()

    @Volatile
    var lastError: String? = null
        private set

    val isConnected: Boolean
        get() = running.get() && socket?.isClosed == false && socket?.isConnected == true

    private val pendingTransactions = ConcurrentHashMap<Double, CompletableDeferred<List<Any?>>>()
    private var publishStartDeferred: CompletableDeferred<String>? = null

    private class ChunkAssembler(
        var timestamp: Int = 0,
        var timestampDelta: Int = 0,
        var messageLength: Int = 0,
        var messageTypeId: Int = 0,
        var messageStreamId: Int = 0,
        var hasExtendedTs: Boolean = false,
        val buffer: ByteArrayOutputStream = ByteArrayOutputStream()
    )

    private val assemblers = mutableMapOf<Int, ChunkAssembler>()

    suspend fun connectAndPublish(
        endpoint: RtmpEndpoint,
        scope: CoroutineScope
    ) = withContext(Dispatchers.IO) {
        if (endpoint.streamKey.isBlank()) {
            throw IllegalArgumentException("YouTube Stream Key is empty. Enter your stream key first.")
        }

        close()
        lastError = null
        bytesWrittenCounter.set(0L)
        inChunkSize = 128
        totalBytesRead = 0L
        lastAckSent = 0L
        assemblers.clear()
        pendingTransactions.clear()
        publishStartDeferred = CompletableDeferred()

        onLog("Connecting ${if (endpoint.useTls) "RTMPS" else "RTMP"} to ${endpoint.host}:${endpoint.port}/${endpoint.app}...")

        val newSocket = createConnectedSocket(endpoint)
        socket = newSocket
        input = DataInputStream(BufferedInputStream(newSocket.getInputStream(), 64 * 1024))
        output = BufferedOutputStream(newSocket.getOutputStream(), 128 * 1024)

        performHandshake(input!!, output!!)
        onLog("RTMP handshake completed.")

        running.set(true)
        readerJob = scope.launch(Dispatchers.IO) {
            runReaderLoop()
        }

        // Upgrade outgoing chunk size to 4096 for efficient H.264/AAC delivery
        sendSetChunkSize(OUT_CHUNK_SIZE)

        // 1. connect
        val connectDeferred = CompletableDeferred<List<Any?>>()
        pendingTransactions[1.0] = connectDeferred
        val connectCmd = ByteArrayOutputStream(256)
        Amf0.writeString(connectCmd, "connect")
        Amf0.writeNumber(connectCmd, 1.0)
        Amf0.writeObject(
            connectCmd,
            linkedMapOf(
                "app" to endpoint.app,
                "type" to "nonprivate",
                "flashVer" to "FMLE/3.0 (compatible; LoopStreamPro/1.0)",
                "tcUrl" to endpoint.tcUrl,
                "fpad" to false,
                "capabilities" to 15.0,
                "audioCodecs" to 3191.0,
                "videoCodecs" to 252.0,
                "videoFunction" to 1.0,
                "objectEncoding" to 0.0
            )
        )
        sendChunk(CSID_COMMAND, 0, MSG_COMMAND_AMF0, 0, connectCmd.toByteArray())
        val connectResp = withTimeout(12_000L) { connectDeferred.await() }
        if (connectResp.firstOrNull() == "_error") {
            throw IOException("RTMP connect rejected: ${extractStatusDescription(connectResp)}")
        }
        onLog("RTMP connect accepted by YouTube.")

        // 2. releaseStream & FCPublish (standard FMLE/OBS sequence)
        val releaseCmd = ByteArrayOutputStream(128)
        Amf0.writeString(releaseCmd, "releaseStream")
        Amf0.writeNumber(releaseCmd, 2.0)
        Amf0.writeNull(releaseCmd)
        Amf0.writeString(releaseCmd, endpoint.streamKey)
        sendChunk(CSID_COMMAND, 0, MSG_COMMAND_AMF0, 0, releaseCmd.toByteArray())

        val fcPubCmd = ByteArrayOutputStream(128)
        Amf0.writeString(fcPubCmd, "FCPublish")
        Amf0.writeNumber(fcPubCmd, 3.0)
        Amf0.writeNull(fcPubCmd)
        Amf0.writeString(fcPubCmd, endpoint.streamKey)
        sendChunk(CSID_COMMAND, 0, MSG_COMMAND_AMF0, 0, fcPubCmd.toByteArray())

        // 3. createStream
        val createStreamDeferred = CompletableDeferred<List<Any?>>()
        pendingTransactions[4.0] = createStreamDeferred
        val createCmd = ByteArrayOutputStream(64)
        Amf0.writeString(createCmd, "createStream")
        Amf0.writeNumber(createCmd, 4.0)
        Amf0.writeNull(createCmd)
        sendChunk(CSID_COMMAND, 0, MSG_COMMAND_AMF0, 0, createCmd.toByteArray())
        val createResp = withTimeout(12_000L) { createStreamDeferred.await() }
        if (createResp.firstOrNull() == "_error") {
            throw IOException("RTMP createStream failed: ${extractStatusDescription(createResp)}")
        }
        publishStreamId = (createResp.getOrNull(3) as? Number)?.toInt() ?: 1
        onLog("RTMP stream created (streamId=$publishStreamId). Publishing...")

        // 4. publish(streamKey, "live")
        val publishCmd = ByteArrayOutputStream(128)
        Amf0.writeString(publishCmd, "publish")
        Amf0.writeNumber(publishCmd, 5.0)
        Amf0.writeNull(publishCmd)
        Amf0.writeString(publishCmd, endpoint.streamKey)
        Amf0.writeString(publishCmd, "live")
        sendChunk(CSID_STREAM_COMMAND, 0, MSG_COMMAND_AMF0, publishStreamId, publishCmd.toByteArray())

        val statusCode = withTimeout(12_000L) { publishStartDeferred!!.await() }
        if (!statusCode.contains("Publish.Start", ignoreCase = true)) {
            throw IOException("YouTube rejected publish: $statusCode")
        }
        onLog("YouTube publish started ($statusCode). Sending live stream!")
    }

    suspend fun sendMetadata(payload: ByteArray) {
        sendChunk(CSID_DATA, 0L, MSG_DATA_AMF0, publishStreamId, payload)
    }

    suspend fun sendVideo(flvTag: ByteArray, timestampMs: Long) {
        sendChunk(CSID_VIDEO, timestampMs.coerceAtLeast(0L), MSG_VIDEO, publishStreamId, flvTag)
    }

    suspend fun sendAudio(flvTag: ByteArray, timestampMs: Long) {
        sendChunk(CSID_AUDIO, timestampMs.coerceAtLeast(0L), MSG_AUDIO, publishStreamId, flvTag)
    }

    private fun createConnectedSocket(endpoint: RtmpEndpoint): Socket {
        return if (endpoint.useTls) {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = factory.createSocket() as SSLSocket
            sslSocket.tcpNoDelay = true
            sslSocket.keepAlive = true
            sslSocket.soTimeout = 30_000
            sslSocket.sendBufferSize = 256 * 1024
            try {
                val params = sslSocket.sslParameters
                params.serverNames = listOf(SNIHostName(endpoint.host))
                sslSocket.sslParameters = params
            } catch (_: Exception) {
                // Fallback if SNIHostName rejects raw IP
            }
            sslSocket.connect(InetSocketAddress(endpoint.host, endpoint.port), 12_000)
            sslSocket.startHandshake()
            sslSocket
        } else {
            val plain = Socket()
            plain.tcpNoDelay = true
            plain.keepAlive = true
            plain.soTimeout = 30_000
            plain.sendBufferSize = 256 * 1024
            plain.connect(InetSocketAddress(endpoint.host, endpoint.port), 12_000)
            plain
        }
    }

    private fun performHandshake(input: DataInputStream, output: BufferedOutputStream) {
        // C0 + C1
        val c0c1 = ByteArray(1 + HANDSHAKE_SIZE)
        c0c1[0] = 0x03 // RTMP version 3
        val randomBytes = Random.nextBytes(HANDSHAKE_SIZE - 8)
        System.arraycopy(randomBytes, 0, c0c1, 9, randomBytes.size)
        output.write(c0c1)
        output.flush()

        // S0 + S1 + S2
        val s0 = input.readUnsignedByte()
        if (s0 != 0x03) {
            throw IOException("Unsupported RTMP version from server: $s0")
        }
        val s1 = ByteArray(HANDSHAKE_SIZE)
        input.readFully(s1)
        val s2 = ByteArray(HANDSHAKE_SIZE)
        input.readFully(s2)

        // C2 echoes S1
        output.write(s1)
        output.flush()
    }

    private suspend fun sendSetChunkSize(size: Int) {
        val payload = byteArrayOf(
            ((size shr 24) and 0x7F).toByte(),
            ((size shr 16) and 0xFF).toByte(),
            ((size shr 8) and 0xFF).toByte(),
            (size and 0xFF).toByte()
        )
        sendChunk(CSID_PROTOCOL, 0, MSG_SET_CHUNK_SIZE, 0, payload)
    }

    private suspend fun sendAck(seqBytes: Long) {
        val v = seqBytes.toInt()
        val payload = byteArrayOf(
            ((v shr 24) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(),
            ((v shr 8) and 0xFF).toByte(),
            (v and 0xFF).toByte()
        )
        sendChunk(CSID_PROTOCOL, 0, MSG_ACK, 0, payload)
    }

    private suspend fun sendWindowAckSize(size: Long) {
        val v = size.toInt()
        val payload = byteArrayOf(
            ((v shr 24) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(),
            ((v shr 8) and 0xFF).toByte(),
            (v and 0xFF).toByte()
        )
        sendChunk(CSID_PROTOCOL, 0, MSG_WINDOW_ACK_SIZE, 0, payload)
    }

    private suspend fun sendPingResponse(timestampPayload: ByteArray) {
        val payload = ByteArray(2 + timestampPayload.size)
        payload[0] = 0x00
        payload[1] = 0x07 // PingResponse event
        System.arraycopy(timestampPayload, 0, payload, 2, timestampPayload.size)
        sendChunk(CSID_PROTOCOL, 0, MSG_USER_CONTROL, 0, payload)
    }

    private suspend fun sendChunk(
        csid: Int,
        rawTimestampMs: Long,
        msgTypeId: Int,
        msgStreamId: Int,
        payload: ByteArray
    ) {
        if (!running.get()) {
            throw IOException(lastError ?: "RTMP socket is closed.")
        }
        writeMutex.withLock {
            val out = output ?: throw IOException("RTMP output stream unavailable.")
            val unsignedTs = rawTimestampMs and 0xFFFFFFFFL
            val timestampMs = unsignedTs.toInt()
            val hasExtendedTs = unsignedTs >= 0x00FFFFFFL
            val tsHeader = if (hasExtendedTs) 0x00FFFFFF else timestampMs

            // Chunk Basic Header (fmt=0, csid 2..63) + 11-byte Message Header
            out.write(csid and 0x3F)
            out.write((tsHeader shr 16) and 0xFF)
            out.write((tsHeader shr 8) and 0xFF)
            out.write(tsHeader and 0xFF)

            val len = payload.size
            out.write((len shr 16) and 0xFF)
            out.write((len shr 8) and 0xFF)
            out.write(len and 0xFF)

            out.write(msgTypeId and 0xFF)

            // messageStreamId is Little-Endian in RTMP chunk header!
            out.write(msgStreamId and 0xFF)
            out.write((msgStreamId shr 8) and 0xFF)
            out.write((msgStreamId shr 16) and 0xFF)
            out.write((msgStreamId shr 24) and 0xFF)

            var headerBytes = 12L
            if (hasExtendedTs) {
                out.write((timestampMs shr 24) and 0xFF)
                out.write((timestampMs shr 16) and 0xFF)
                out.write((timestampMs shr 8) and 0xFF)
                out.write(timestampMs and 0xFF)
                headerBytes += 4L
            }

            var offset = 0
            while (offset < len) {
                if (offset > 0) {
                    // fmt=3 continuation header
                    out.write(0xC0 or (csid and 0x3F))
                    headerBytes += 1L
                    if (hasExtendedTs) {
                        out.write((timestampMs shr 24) and 0xFF)
                        out.write((timestampMs shr 16) and 0xFF)
                        out.write((timestampMs shr 8) and 0xFF)
                        out.write(timestampMs and 0xFF)
                        headerBytes += 4L
                    }
                }
                val chunkLen = minOf(OUT_CHUNK_SIZE, len - offset)
                out.write(payload, offset, chunkLen)
                offset += chunkLen
            }

            out.flush()
            bytesWrittenCounter.addAndGet(headerBytes + len)
        }
    }

    private suspend fun runReaderLoop() {
        val inp = input ?: return
        try {
            while (running.get()) {
                val firstByte = try {
                    readTrackedByte(inp)
                } catch (_: SocketTimeoutException) {
                    // Normal when YouTube sends no control messages during an active publish
                    continue
                }
                val fmt = (firstByte shr 6) and 0x03
                var csid = firstByte and 0x3F
                if (csid == 0) {
                    csid = readTrackedByte(inp) + 64
                } else if (csid == 1) {
                    val b1 = readTrackedByte(inp)
                    val b2 = readTrackedByte(inp)
                    csid = b1 + (b2 * 256) + 64
                }

                val asm = assemblers.getOrPut(csid) { ChunkAssembler() }
                when (fmt) {
                    0 -> {
                        val ts = readTrackedUInt24(inp)
                        val msgLen = readTrackedUInt24(inp)
                        val msgType = readTrackedByte(inp)
                        val streamId = readTrackedInt32LE(inp)
                        asm.hasExtendedTs = ts == 0x00FFFFFF
                        asm.timestamp = if (asm.hasExtendedTs) readTrackedInt32BE(inp) else ts
                        asm.timestampDelta = 0
                        asm.messageLength = msgLen
                        asm.messageTypeId = msgType
                        asm.messageStreamId = streamId
                    }
                    1 -> {
                        val delta = readTrackedUInt24(inp)
                        val msgLen = readTrackedUInt24(inp)
                        val msgType = readTrackedByte(inp)
                        asm.hasExtendedTs = delta == 0x00FFFFFF
                        asm.timestampDelta = if (asm.hasExtendedTs) readTrackedInt32BE(inp) else delta
                        asm.timestamp += asm.timestampDelta
                        asm.messageLength = msgLen
                        asm.messageTypeId = msgType
                    }
                    2 -> {
                        val delta = readTrackedUInt24(inp)
                        asm.hasExtendedTs = delta == 0x00FFFFFF
                        asm.timestampDelta = if (asm.hasExtendedTs) readTrackedInt32BE(inp) else delta
                        asm.timestamp += asm.timestampDelta
                    }
                    3 -> {
                        if (asm.hasExtendedTs) {
                            readTrackedInt32BE(inp)
                        }
                    }
                }

                val remaining = asm.messageLength - asm.buffer.size()
                if (remaining > 0) {
                    val toRead = minOf(inChunkSize, remaining)
                    val chunk = ByteArray(toRead)
                    inp.readFully(chunk)
                    totalBytesRead += toRead
                    asm.buffer.write(chunk)
                }

                if (totalBytesRead - lastAckSent >= windowAckSize / 2) {
                    lastAckSent = totalBytesRead
                    try {
                        sendAck(totalBytesRead)
                    } catch (_: Exception) {
                        break
                    }
                }

                if (asm.buffer.size() >= asm.messageLength) {
                    val payload = asm.buffer.toByteArray()
                    asm.buffer.reset()
                    handleMessage(asm.messageTypeId, payload)
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                lastError = e.message ?: "Connection closed by server"
                running.set(false)
                pendingTransactions.values.forEach { it.completeExceptionally(e) }
                publishStartDeferred?.let { if (!it.isCompleted) it.completeExceptionally(e) }
            }
        }
    }

    private suspend fun handleMessage(msgTypeId: Int, payload: ByteArray) {
        when (msgTypeId) {
            MSG_SET_CHUNK_SIZE -> {
                if (payload.size >= 4) {
                    val newSize = ((payload[0].toInt() and 0x7F) shl 24) or
                        ((payload[1].toInt() and 0xFF) shl 16) or
                        ((payload[2].toInt() and 0xFF) shl 8) or
                        (payload[3].toInt() and 0xFF)
                    if (newSize in 1..65536) {
                        inChunkSize = newSize
                    }
                }
            }
            MSG_WINDOW_ACK_SIZE -> {
                if (payload.size >= 4) {
                    windowAckSize = (((payload[0].toInt() and 0xFF) shl 24) or
                        ((payload[1].toInt() and 0xFF) shl 16) or
                        ((payload[2].toInt() and 0xFF) shl 8) or
                        (payload[3].toInt() and 0xFF)).toLong().coerceAtLeast(100_000L)
                }
            }
            MSG_SET_PEER_BANDWIDTH -> {
                if (payload.size >= 4) {
                    val size = (((payload[0].toInt() and 0xFF) shl 24) or
                        ((payload[1].toInt() and 0xFF) shl 16) or
                        ((payload[2].toInt() and 0xFF) shl 8) or
                        (payload[3].toInt() and 0xFF)).toLong().coerceAtLeast(100_000L)
                    windowAckSize = size
                    try {
                        sendWindowAckSize(size)
                    } catch (_: Exception) {
                        // Ignore
                    }
                }
            }
            MSG_USER_CONTROL -> {
                if (payload.size >= 2) {
                    val eventType = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                    if (eventType == 6) { // PingRequest
                        val pingData = payload.copyOfRange(2, payload.size)
                        try {
                            sendPingResponse(pingData)
                        } catch (_: Exception) {
                            // Ignore
                        }
                    }
                }
            }
            MSG_COMMAND_AMF0 -> {
                val decoded = try {
                    Amf0.decodeAll(payload)
                } catch (_: Exception) {
                    return
                }
                val cmdName = decoded.getOrNull(0) as? String ?: return
                val txnId = (decoded.getOrNull(1) as? Number)?.toDouble() ?: -1.0

                when (cmdName) {
                    "_result", "_error" -> {
                        val pending = pendingTransactions.remove(txnId)
                        if (pending != null) {
                            pending.complete(decoded)
                        } else if (cmdName == "_error") {
                            val errMsg = extractStatusDescription(decoded)
                            lastError = errMsg
                            publishStartDeferred?.let {
                                if (!it.isCompleted) it.complete(errMsg)
                            }
                        }
                    }
                    "onStatus" -> {
                        val info = decoded.getOrNull(3) as? Map<*, *>
                        val code = info?.get("code") as? String ?: "Unknown"
                        val level = info?.get("level") as? String ?: ""
                        val desc = info?.get("description") as? String
                        val msg = if (!desc.isNullOrBlank()) "$code ($desc)" else code
                        if (code.contains("Publish.Start", ignoreCase = true)) {
                            publishStartDeferred?.let { if (!it.isCompleted) it.complete(code) }
                        } else if (level.equals("error", ignoreCase = true) ||
                            code.contains("Failed", ignoreCase = true) ||
                            code.contains("BadName", ignoreCase = true) ||
                            code.contains("Error", ignoreCase = true) ||
                            code.contains("Rejected", ignoreCase = true) ||
                            code.contains("Unpublish", ignoreCase = true)
                        ) {
                            lastError = msg
                            publishStartDeferred?.let { if (!it.isCompleted) it.complete(msg) }
                            // Drop dead mid-stream publish so service reconnects immediately
                            if (publishStartDeferred?.isCompleted == true) {
                                running.set(false)
                            }
                        } else {
                            onLog("RTMP status: $msg")
                        }
                    }
                    "onFCPublish" -> {
                        val info = decoded.getOrNull(3) as? Map<*, *>
                        val code = info?.get("code") as? String
                        if (!code.isNullOrBlank()) {
                            onLog("Server FCPublish: $code")
                        }
                    }
                }
            }
            MSG_ABORT, MSG_ACK -> {
                // Safely ignore
            }
        }
    }

    private fun extractStatusDescription(decoded: List<Any?>): String {
        val info = decoded.getOrNull(3) as? Map<*, *>
        val code = info?.get("code") as? String
        val desc = info?.get("description") as? String
        return listOfNotNull(code, desc).joinToString(" - ").ifBlank { "Server rejected request" }
    }

    private fun readTrackedByte(inp: DataInputStream): Int {
        val b = inp.readUnsignedByte()
        totalBytesRead += 1
        return b
    }

    private fun readTrackedUInt24(inp: DataInputStream): Int {
        val b0 = readTrackedByte(inp)
        val b1 = readTrackedByte(inp)
        val b2 = readTrackedByte(inp)
        return (b0 shl 16) or (b1 shl 8) or b2
    }

    private fun readTrackedInt32BE(inp: DataInputStream): Int {
        val b0 = readTrackedByte(inp)
        val b1 = readTrackedByte(inp)
        val b2 = readTrackedByte(inp)
        val b3 = readTrackedByte(inp)
        return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }

    private fun readTrackedInt32LE(inp: DataInputStream): Int {
        val b0 = readTrackedByte(inp)
        val b1 = readTrackedByte(inp)
        val b2 = readTrackedByte(inp)
        val b3 = readTrackedByte(inp)
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun close() {
        running.set(false)
        readerJob?.cancel()
        readerJob = null
        try {
            output?.close()
        } catch (_: Exception) {
        }
        try {
            input?.close()
        } catch (_: Exception) {
        }
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        output = null
        input = null
        socket = null
        pendingTransactions.values.forEach { it.cancel() }
        pendingTransactions.clear()
        publishStartDeferred?.let { if (!it.isCompleted) it.cancel() }
    }
}
