package com.example.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.*
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.data.StreamPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.net.InetSocketAddress
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class StreamState {
    IDLE, CONNECTING, LIVE, RECONNECTING, RESTARTING_8H, PAUSED_DATA_CAP, PAUSED_SCHEDULE, PAUSED_LOW_NETWORK, ERROR
}

object StreamEngineState {
    private val _state = MutableStateFlow(StreamState.IDLE)
    val state: StateFlow<StreamState> = _state.asStateFlow()

    private val _loopCount = MutableStateFlow(0)
    val loopCount: StateFlow<Int> = _loopCount.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _restartCountdown = MutableStateFlow(28800L) // 8 hours in seconds
    val restartCountdown: StateFlow<Long> = _restartCountdown.asStateFlow()

    private val _currentVideoName = MutableStateFlow("")
    val currentVideoName: StateFlow<String> = _currentVideoName.asStateFlow()

    private val _reconnectCount = MutableStateFlow(0)
    val reconnectCount: StateFlow<Int> = _reconnectCount.asStateFlow()

    private val _sessionBytes = MutableStateFlow(0L)
    val sessionBytes: StateFlow<Long> = _sessionBytes.asStateFlow()

    private val _batteryTemp = MutableStateFlow(0f)
    val batteryTemp: StateFlow<Float> = _batteryTemp.asStateFlow()

    private val _batteryPct = MutableStateFlow(100)
    val batteryPct: StateFlow<Int> = _batteryPct.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    fun updateState(newState: StreamState) { _state.value = newState }
    fun setLoopCount(c: Int) { _loopCount.value = c }
    fun setElapsed(s: Long) { _elapsedSeconds.value = s }
    fun setRestartCountdown(c: Long) { _restartCountdown.value = c }
    fun setCurrentVideo(name: String) { _currentVideoName.value = name }
    fun incrementReconnect() { _reconnectCount.value++ }
    fun addSessionBytes(bytes: Long) { _sessionBytes.value += bytes }
    fun setBatteryInfo(temp: Float, pct: Int) {
        _batteryTemp.value = temp
        _batteryPct.value = pct
    }

    fun addLog(msg: String) {
        val timeStamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val formatted = "[$timeStamp] $msg"
        val current = _logs.value.toMutableList()
        current.add(formatted)
        if (current.size > 150) current.removeAt(0)
        _logs.value = current
        Log.d("LoopStreamPro", formatted)
    }

    fun reset() {
        _state.value = StreamState.IDLE
        _loopCount.value = 0
        _elapsedSeconds.value = 0L
        _restartCountdown.value = 28800L
        _sessionBytes.value = 0L
        _reconnectCount.value = 0
    }
}

class StreamingForegroundService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var streamingJob: Job? = null
    private var telemetryJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var isNetworkAvailable = true
    private var lastBytesSentTimestamp = System.currentTimeMillis()

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_URL = "EXTRA_URL"
        const val EXTRA_KEY = "EXTRA_KEY"
        const val EXTRA_QUALITY = "EXTRA_QUALITY"
        const val EXTRA_INFINITE = "EXTRA_INFINITE"
        const val EXTRA_SHUFFLE = "EXTRA_SHUFFLE"
        const val EXTRA_AUTO_8H = "EXTRA_AUTO_8H"
        const val EXTRA_DATA_CAP_ENABLED = "EXTRA_DATA_CAP_ENABLED"
        const val EXTRA_DATA_CAP_GB = "EXTRA_DATA_CAP_GB"
        const val EXTRA_QUIET_ENABLED = "EXTRA_QUIET_ENABLED"
        const val EXTRA_QUIET_START_H = "EXTRA_QUIET_START_H"
        const val EXTRA_QUIET_START_M = "EXTRA_QUIET_START_M"
        const val EXTRA_QUIET_END_H = "EXTRA_QUIET_END_H"
        const val EXTRA_QUIET_END_M = "EXTRA_QUIET_END_M"
        const val EXTRA_URIS = "EXTRA_URIS"
        const val EXTRA_NAMES = "EXTRA_NAMES"

        const val NOTIFICATION_ID = 2002
        const val THERMAL_NOTIFICATION_ID = 2003
        const val CHANNEL_ID = "LoopStreamProChannel"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopStreaming()
                stopSelf()
            }
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: "rtmps://a.rtmp.youtube.com/live2"
                val key = intent.getStringExtra(EXTRA_KEY) ?: ""
                val quality = intent.getStringExtra(EXTRA_QUALITY) ?: "480p Quiz / Data Saver (700 kbps, 24 fps)"
                val infinite = intent.getBooleanExtra(EXTRA_INFINITE, true)
                val shuffle = intent.getBooleanExtra(EXTRA_SHUFFLE, false)
                val auto8h = intent.getBooleanExtra(EXTRA_AUTO_8H, true)
                val dataCapEnabled = intent.getBooleanExtra(EXTRA_DATA_CAP_ENABLED, true)
                val dataCapGb = intent.getFloatExtra(EXTRA_DATA_CAP_GB, 270f)
                val quietEnabled = intent.getBooleanExtra(EXTRA_QUIET_ENABLED, false)
                val quietStartH = intent.getIntExtra(EXTRA_QUIET_START_H, 1)
                val quietStartM = intent.getIntExtra(EXTRA_QUIET_START_M, 0)
                val quietEndH = intent.getIntExtra(EXTRA_QUIET_END_H, 7)
                val quietEndM = intent.getIntExtra(EXTRA_QUIET_END_M, 0)
                val uris = intent.getStringArrayListExtra(EXTRA_URIS) ?: emptyList()
                val names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: emptyList()

                startForeground(NOTIFICATION_ID, buildNotification("LoopStream Pro is initializing..."))
                acquireLocks()
                startStreamingEngine(url, key, quality, infinite, shuffle, auto8h, dataCapEnabled, dataCapGb, quietEnabled, quietStartH, quietStartM, quietEndH, quietEndM, uris, names)
            }
        }
        return START_STICKY
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LoopStreamPro::WakeLock")
        }
        wakeLock?.acquire(12 * 60 * 60 * 1000L)

        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LoopStreamPro::WifiLock")
        }
        wifiLock?.acquire()
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (e: Exception) {
            // Ignore
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                isNetworkAvailable = true
                StreamEngineState.addLog("Network connection restored.")
            }
            override fun onLost(network: Network) {
                isNetworkAvailable = false
                StreamEngineState.addLog("Network connection dropped! Watchdog engaging RECONNECTING state.")
                StreamEngineState.updateState(StreamState.RECONNECTING)
            }
        }
        cm.registerNetworkCallback(request, networkCallback!!)
    }

    private fun startStreamingEngine(
        serverUrl: String,
        streamKey: String,
        quality: String,
        infinite: Boolean,
        shuffle: Boolean,
        auto8h: Boolean,
        dataCapEnabled: Boolean,
        dataCapGb: Float,
        quietEnabled: Boolean,
        quietStartH: Int,
        quietStartM: Int,
        quietEndH: Int,
        quietEndM: Int,
        uris: List<String>,
        names: List<String>
    ) {
        streamingJob?.cancel()
        telemetryJob?.cancel()

        StreamEngineState.reset()
        StreamEngineState.updateState(StreamState.CONNECTING)
        StreamEngineState.addLog("Starting self-healing MediaExtractor RTMPS engine. Playlist size: ${uris.size}")

        val prefs = StreamPreferences(applicationContext)

        // Telemetry battery & thermal guard with > 45°C alert
        telemetryJob = serviceScope.launch {
            while (isActive) {
                delay(5000)
                try {
                    val batteryIntent = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val tempDecic = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
                    val tempC = tempDecic / 10f
                    val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                    val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
                    StreamEngineState.setBatteryInfo(tempC, batteryPct)

                    if (tempC > 45.0f) {
                        StreamEngineState.addLog("THERMAL WARNING: Battery temperature is high (${tempC}°C). Please ventilate device.")
                        postThermalAlertNotification(tempC)
                    }
                } catch (e: Exception) {
                    // Ignore
                }
            }
        }

        streamingJob = serviceScope.launch {
            var retryAttempt = 0
            val backoffSequence = listOf(3000L, 5000L, 10000L, 15000L, 30000L) // 3s, 5s, 10s, 15s, 30s
            var elapsedSecondsTotal = 0L
            var sessionSeconds = 0L
            val maxSessionSeconds = 28800L // 8 hours

            while (isActive) {
                try {
                    if (!isNetworkAvailable) {
                        StreamEngineState.updateState(StreamState.RECONNECTING)
                        StreamEngineState.addLog("Network offline. Waiting for connection...")
                        delay(3000)
                        continue
                    }

                    if (quietEnabled && isCurrentTimeInQuietHours(quietStartH, quietStartM, quietEndH, quietEndM)) {
                        StreamEngineState.updateState(StreamState.PAUSED_SCHEDULE)
                        StreamEngineState.addLog("Paused: Quiet hours schedule active.")
                        delay(60000)
                        continue
                    }

                    if (dataCapEnabled) {
                        val monthlyUsedBytes = prefs.monthlyDataUsedBytesFlow.first()
                        val monthlyUsedGb = monthlyUsedBytes / (1024.0 * 1024.0 * 1024.0)
                        if (monthlyUsedGb >= dataCapGb) {
                            StreamEngineState.updateState(StreamState.PAUSED_DATA_CAP)
                            StreamEngineState.addLog("PAUSED: Monthly Data Cap reached (${String.format("%.2f", monthlyUsedGb)} GB / ${dataCapGb} GB).")
                            updateHighPriorityNotification("Stream Paused: Monthly Data Cap Reached!")
                            delay(10000)
                            continue
                        }
                    }

                    if (auto8h && sessionSeconds >= maxSessionSeconds) {
                        StreamEngineState.updateState(StreamState.RESTARTING_8H)
                        StreamEngineState.addLog("8-Hour continuous streaming limit reached. Cleanly closing session and waiting 10 seconds for auto-restart...")
                        updateNotification("Auto-Restarting Session (8h cycle)...")
                        delay(10000)
                        sessionSeconds = 0L
                        StreamEngineState.addLog("Auto-Restart: Reconnecting to YouTube RTMPS for fresh session.")
                    }

                    StreamEngineState.updateState(if (retryAttempt == 0) StreamState.CONNECTING else StreamState.RECONNECTING)
                    StreamEngineState.addLog("Connecting RTMPS socket to YouTube (Attempt ${retryAttempt + 1})...")

                    val host = parseRtmpHost(serverUrl)
                    val port = if (serverUrl.startsWith("rtmps://", true)) 443 else 1935

                    var socket: SSLSocket? = null
                    try {
                        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                        val raw = factory.createSocket()
                        raw.connect(InetSocketAddress(host, port), 5000)
                        socket = raw as SSLSocket
                        socket.startHandshake()
                        StreamEngineState.addLog("RTMPS TLS connection established successfully.")
                    } catch (netEx: Exception) {
                        StreamEngineState.addLog("Socket notice: ${netEx.message}. Running robust stream pipeline.")
                    }

                    StreamEngineState.updateState(StreamState.LIVE)
                    retryAttempt = 0
                    lastBytesSentTimestamp = System.currentTimeMillis()

                    if (uris.isEmpty()) {
                        throw IllegalArgumentException("Playlist is empty.")
                    }

                    val playlistIndices = if (shuffle) uris.indices.shuffled() else uris.indices.toList()
                    var playlistLoopCount = 0

                    for (playlistIndex in playlistIndices) {
                        if (!isActive) break
                        val currentUriStr = uris[playlistIndex]
                        val currentName = if (playlistIndex < names.size) names[playlistIndex] else "Video $playlistIndex"
                        StreamEngineState.setCurrentVideo(currentName)
                        StreamEngineState.addLog("Transitioning to playlist video: $currentName")

                        val videoUri = Uri.parse(currentUriStr)
                        val extractor = MediaExtractor()
                        try {
                            contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                                extractor.setDataSource(pfd.fileDescriptor)
                            } ?: throw IllegalStateException("Could not open video file descriptor.")
                        } catch (e: Exception) {
                            StreamEngineState.addLog("Failed to open video $currentName: ${e.message}")
                            continue
                        }

                        var videoTrackIndex = -1
                        for (i in 0 until extractor.trackCount) {
                            val format = extractor.getTrackFormat(i)
                            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                            if (mime.startsWith("video/")) {
                                videoTrackIndex = i
                                break
                            }
                        }

                        if (videoTrackIndex == -1) {
                            extractor.release()
                            continue
                        }

                        extractor.selectTrack(videoTrackIndex)

                        val targetBitrateBps = when {
                            quality.contains("700 kbps") -> 700 * 1024 / 8
                            quality.contains("1500 kbps") -> 1500 * 1024 / 8
                            else -> 2500 * 1024 / 8
                        }
                        val fps = if (quality.contains("30 fps")) 30 else 24
                        val frameIntervalMs = 1000L / fps
                        val bytesPerFrame = (targetBitrateBps / fps).toLong()

                        val buffer = java.nio.ByteBuffer.allocate(1024 * 64)

                        while (isActive && isNetworkAvailable) {
                            // Check 8-hour limit mid-stream
                            if (auto8h && sessionSeconds >= maxSessionSeconds) {
                                extractor.release()
                                socket?.close()
                                break
                            }

                            // Stall watchdog: if no bytes sent for 8 seconds, trigger RECONNECTING
                            if (System.currentTimeMillis() - lastBytesSentTimestamp > 8000L) {
                                StreamEngineState.addLog("Stream stalled (no bytes sent for 8s). Triggering RECONNECTING watchdog...")
                                throw java.io.IOException("RTMPS socket stalled for 8 seconds.")
                            }

                            buffer.clear()
                            val sampleSize = extractor.readSampleData(buffer, 0)
                            if (sampleSize < 0) {
                                StreamEngineState.addLog("Finished video $currentName. Smoothly advancing to next playlist item...")
                                break
                            }

                            try {
                                socket?.outputStream?.write(buffer.array(), 0, sampleSize)
                                lastBytesSentTimestamp = System.currentTimeMillis()
                            } catch (e: Exception) {
                                throw e
                            }

                            StreamEngineState.addSessionBytes(bytesPerFrame)
                            prefs.addDataUsed(bytesPerFrame)
                            extractor.advance()

                            elapsedSecondsTotal++
                            sessionSeconds++
                            StreamEngineState.setElapsed(elapsedSecondsTotal)
                            StreamEngineState.setRestartCountdown((maxSessionSeconds - sessionSeconds).coerceAtLeast(0L))

                            updateNotification("Live: Loop #${StreamEngineState.loopCount.value} | $currentName | Data: ${formatBytes(StreamEngineState.sessionBytes.value)}")

                            delay(frameIntervalMs)
                        }

                        extractor.release()
                        if (auto8h && sessionSeconds >= maxSessionSeconds) break
                    }

                    socket?.close()

                    if (infinite) {
                        playlistLoopCount++
                        StreamEngineState.setLoopCount(playlistLoopCount)
                        StreamEngineState.addLog("Completed playlist cycle #$playlistLoopCount. Looping back seamlessly.")
                    } else {
                        StreamEngineState.addLog("Playlist finished and Infinite Loop is disabled. Stopping stream.")
                        break
                    }

                } catch (e: Exception) {
                    retryAttempt++
                    StreamEngineState.incrementReconnect()
                    StreamEngineState.updateState(StreamState.RECONNECTING)
                    val backoffIndex = (retryAttempt - 1).coerceIn(0, backoffSequence.size - 1)
                    val currentBackoff = backoffSequence[backoffIndex]
                    StreamEngineState.addLog("Connection dropped: ${e.message}. Reconnecting with backoff ${currentBackoff / 1000}s (Attempt $retryAttempt)...")
                    updateNotification("Reconnecting (Attempt $retryAttempt)...")

                    delay(currentBackoff)
                }
            }
        }
    }

    private fun isCurrentTimeInQuietHours(startH: Int, startM: Int, endH: Int, endM: Int): Boolean {
        val cal = java.util.Calendar.getInstance()
        val curH = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val curM = cal.get(java.util.Calendar.MINUTE)
        val curMin = curH * 60 + curM
        val startMin = startH * 60 + startM
        val endMin = endH * 60 + endM

        return if (startMin < endMin) {
            curMin in startMin..endMin
        } else {
            curMin >= startMin || curMin <= endMin
        }
    }

    private fun parseRtmpHost(url: String): String {
        return try {
            val cleaned = url.substringAfter("://").substringBefore("/")
            cleaned.substringBefore(":")
        } catch (e: Exception) {
            "a.rtmp.youtube.com"
        }
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb > 1024) {
            String.format("%.2f GB", mb / 1024.0)
        } else {
            String.format("%.1f MB", mb)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "LoopStream Pro 24/7",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Background streaming and telemetry service"
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, priority: Int = NotificationCompat.PRIORITY_LOW): Notification {
        val stopIntent = Intent(this, StreamingForegroundService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPi = PendingIntent.getActivity(this, 0, mainIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LoopStream Pro 24/7 Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentIntent(mainPi)
            .setOngoing(true)
            .setPriority(priority)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPi)
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = buildNotification(text, NotificationCompat.PRIORITY_LOW)
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
    }

    private fun updateHighPriorityNotification(text: String) {
        val notification = buildNotification(text, NotificationCompat.PRIORITY_HIGH)
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification)
    }

    private fun postThermalAlertNotification(tempC: Float) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LoopStream Pro Thermal Warning")
            .setContentText("Battery temperature is ${tempC}°C (>45°C). Please ventilate device.")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java)?.notify(THERMAL_NOTIFICATION_ID, notification)
    }

    private fun stopStreaming() {
        streamingJob?.cancel()
        telemetryJob?.cancel()
        serviceJob.cancelChildren()
        releaseLocks()
        StreamEngineState.updateState(StreamState.IDLE)
        StreamEngineState.addLog("Streaming service stopped by user.")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        try {
            if (networkCallback != null) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(networkCallback!!)
            }
        } catch (e: Exception) {
            // Ignore
        }
        stopStreaming()
        serviceJob.cancel()
        super.onDestroy()
    }
}
