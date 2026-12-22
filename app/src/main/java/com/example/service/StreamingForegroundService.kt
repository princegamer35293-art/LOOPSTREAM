package com.example.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.*
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.data.StreamPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.nio.ByteBuffer

enum class StreamState {
    IDLE, CONNECTING, LIVE, RECONNECTING, RESTARTING_8H, PAUSED_DATA_CAP, PAUSED_SCHEDULE, PAUSED_THERMAL, PAUSED_LOW_NETWORK, ERROR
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

    private val _currentBitrateKbps = MutableStateFlow(0)
    val currentBitrateKbps: StateFlow<Int> = _currentBitrateKbps.asStateFlow()

    private val _bitrateHistory = MutableStateFlow<List<Float>>(emptyList())
    val bitrateHistory: StateFlow<List<Float>> = _bitrateHistory.asStateFlow()

    private val _videoFramesSent = MutableStateFlow(0L)
    val videoFramesSent: StateFlow<Long> = _videoFramesSent.asStateFlow()

    private val _audioFramesSent = MutableStateFlow(0L)
    val audioFramesSent: StateFlow<Long> = _audioFramesSent.asStateFlow()

    private val _streamResolution = MutableStateFlow("")
    val streamResolution: StateFlow<String> = _streamResolution.asStateFlow()

    private val _streamFps = MutableStateFlow(0)
    val streamFps: StateFlow<Int> = _streamFps.asStateFlow()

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
    fun setBitrateSample(kbps: Int) {
        _currentBitrateKbps.value = kbps
        val updated = (_bitrateHistory.value + kbps.toFloat()).takeLast(32)
        _bitrateHistory.value = updated
    }
    fun setFrameCounters(video: Long, audio: Long) {
        _videoFramesSent.value = video
        _audioFramesSent.value = audio
    }
    fun setStreamMeta(resolution: String, fps: Int) {
        _streamResolution.value = resolution
        _streamFps.value = fps
    }
    fun setBatteryInfo(temp: Float, pct: Int) {
        _batteryTemp.value = temp
        _batteryPct.value = pct
    }
    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun addLog(msg: String) {
        val timeStamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val formatted = "[$timeStamp] $msg"
        val current = _logs.value.toMutableList()
        current.add(formatted)
        if (current.size > 200) current.removeAt(0)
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
        _currentBitrateKbps.value = 0
        _bitrateHistory.value = emptyList()
        _videoFramesSent.value = 0L
        _audioFramesSent.value = 0L
        _streamResolution.value = ""
        _streamFps.value = 0
    }
}

class StreamingForegroundService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var streamingJob: Job? = null
    private var telemetryJob: Job? = null
    private var watchdogJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var isNetworkAvailable = true
    @Volatile private var skipNextRequested = false
    @Volatile private var thermalPaused = false
    @Volatile private var userRequestedStop = false
    @Volatile private var lastBytesSentTimestamp = SystemClock.elapsedRealtime()
    @Volatile private var activePublisher: RtmpPublisher? = null
    @Volatile private var lastWakeLockRenewMs = 0L

    companion object {
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_SKIP_NEXT = "ACTION_SKIP_NEXT"
        const val ACTION_AUTO_RESUME = "ACTION_AUTO_RESUME"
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
        const val EXTRA_THERMAL_GUARD = "EXTRA_THERMAL_GUARD"
        const val EXTRA_URIS = "EXTRA_URIS"
        const val EXTRA_NAMES = "EXTRA_NAMES"

        const val NOTIFICATION_ID = 2002
        const val THERMAL_NOTIFICATION_ID = 2003
        const val ALERT_NOTIFICATION_ID = 2004
        const val CHANNEL_ID = "LoopStreamProChannel"
        const val DEFAULT_YOUTUBE_RTMPS = "rtmps://a.rtmps.youtube.com/live2"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_AUTO_RESUME) {
            // System restarted or watchdog woke the service after background kill: resume seamlessly
            startForegroundSafe(buildNotification("Restoring 24/7 live stream..."))
            acquireLocks()
            serviceScope.launch {
                val prefs = StreamPreferences(applicationContext)
                val wasStreaming = try { prefs.wasStreamingFlow.first() } catch (_: Exception) { false }
                if (!wasStreaming) {
                    releaseLocks()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }
                val url = prefs.serverUrlFlow.first().ifBlank { DEFAULT_YOUTUBE_RTMPS }
                val key = prefs.streamKeyFlow.first()
                val quality = prefs.qualityFlow.first()
                val infinite = prefs.infiniteLoopFlow.first()
                val shuffle = prefs.shuffleFlow.first()
                val auto8h = prefs.autoRestart8hFlow.first()
                val dataCapEnabled = prefs.dataCapEnabledFlow.first()
                val dataCapGb = prefs.dataCapLimitGbFlow.first()
                val quietEnabled = prefs.quietHoursEnabledFlow.first()
                val quietStartH = prefs.quietStartHourFlow.first()
                val quietStartM = prefs.quietStartMinuteFlow.first()
                val quietEndH = prefs.quietEndHourFlow.first()
                val quietEndM = prefs.quietEndMinuteFlow.first()
                val thermalGuard = prefs.thermalGuardEnabledFlow.first()
                val uris = prefs.playlistUrisFlow.first()
                val names = prefs.playlistNamesFlow.first()

                if (key.isBlank() || uris.isEmpty()) {
                    prefs.saveWasStreaming(false)
                    releaseLocks()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }

                userRequestedStop = false
                StreamEngineState.addLog("Service auto-resumed after background interruption...")
                startStreamingEngine(
                    url, key, quality, infinite, shuffle, auto8h,
                    dataCapEnabled, dataCapGb, quietEnabled,
                    quietStartH, quietStartM, quietEndH, quietEndM,
                    thermalGuard, uris, names
                )
            }
            return START_STICKY
        }

        when (intent.action) {
            ACTION_STOP -> {
                userRequestedStop = true
                recordStopReason("Stopped by user")
                serviceScope.launch {
                    try { StreamPreferences(applicationContext).saveWasStreaming(false) } catch (_: Exception) {}
                }
                stopStreaming(byUser = true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SKIP_NEXT -> {
                skipNextRequested = true
                StreamEngineState.addLog("Skipping to next video in playlist...")
            }
            ACTION_START -> {
                userRequestedStop = false
                val url = intent.getStringExtra(EXTRA_URL)?.trim().takeUnless { it.isNullOrBlank() } ?: DEFAULT_YOUTUBE_RTMPS
                val key = intent.getStringExtra(EXTRA_KEY)?.trim() ?: ""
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
                val thermalGuard = intent.getBooleanExtra(EXTRA_THERMAL_GUARD, true)
                val uris = intent.getStringArrayListExtra(EXTRA_URIS) ?: emptyList()
                val names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: emptyList()

                serviceScope.launch {
                    try { StreamPreferences(applicationContext).saveWasStreaming(true) } catch (_: Exception) {}
                }
                startForegroundSafe(buildNotification("LoopStream Pro is initializing..."))
                acquireLocks()
                startStreamingEngine(
                    url, key, quality, infinite, shuffle, auto8h,
                    dataCapEnabled, dataCapGb, quietEnabled,
                    quietStartH, quietStartM, quietEndH, quietEndM,
                    thermalGuard, uris, names
                )
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!userRequestedStop) {
            StreamEngineState.addLog("App swiped from Recents — scheduling keep-alive guard.")
            recordStopReason("App swiped from Recents (auto-resume scheduled)")
            scheduleRestartIfNeeded()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        StreamEngineState.addLog("Android foreground timeout hit (type=$fgsType). Scheduling recovery notice...")
        recordStopReason("Android OS foreground timeout (type=$fgsType)")
        postAlertNotification("Stream Interrupted by OS", "Android paused background streaming. Open LoopStream Pro and tap Start.")
        stopStreaming(byUser = false)
        stopSelf()
    }

    private fun scheduleRestartIfNeeded() {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val restartIntent = Intent(applicationContext, StreamingForegroundService::class.java).apply {
                action = ACTION_AUTO_RESUME
            }
            val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(applicationContext, 9001, restartIntent, flags)
            } else {
                PendingIntent.getService(applicationContext, 9001, restartIntent, flags)
            }
            val triggerAt = SystemClock.elapsedRealtime() + 2500L
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        } catch (e: Exception) {
            StreamEngineState.addLog("Auto-resume schedule notice: ${e.message}")
        }
    }

    private fun recordStopReason(reason: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        CoroutineScope(Dispatchers.IO).launch {
            try { StreamPreferences(applicationContext).saveLastStopReason("[$ts] $reason") } catch (_: Exception) {}
        }
    }

    private fun startForegroundSafe(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LoopStreamPro::WakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            val now = SystemClock.elapsedRealtime()
            if (wakeLock?.isHeld != true || now - lastWakeLockRenewMs > 4 * 60 * 60 * 1000L) {
                wakeLock?.acquire(12 * 60 * 60 * 1000L)
                lastWakeLockRenewMs = now
            }

            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "LoopStreamPro::WifiLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        } catch (e: Exception) {
            StreamEngineState.addLog("Lock notice: ${e.message}")
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
    }

    private fun checkActiveInternet(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        isNetworkAvailable = checkActiveInternet()
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                isNetworkAvailable = true
                StreamEngineState.addLog("Network connection active.")
            }

            override fun onLost(network: Network) {
                // Re-check active network so Wi-Fi/Mobile handover does NOT falsely mark device offline
                val stillOnline = checkActiveInternet()
                isNetworkAvailable = stillOnline
                if (!stillOnline) {
                    StreamEngineState.addLog("Network connection dropped! Waiting to reconnect...")
                } else {
                    StreamEngineState.addLog("Previous network interface switched; internet remains active.")
                }
            }
        }
        try {
            cm.registerNetworkCallback(request, networkCallback!!)
        } catch (e: Exception) {
            StreamEngineState.addLog("Network monitor notice: ${e.message}")
        }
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
        thermalGuard: Boolean,
        uris: List<String>,
        names: List<String>
    ) {
        streamingJob?.cancel()
        telemetryJob?.cancel()
        watchdogJob?.cancel()
        activePublisher?.close()
        skipNextRequested = false
        thermalPaused = false

        StreamEngineState.reset()

        if (streamKey.isBlank()) {
            StreamEngineState.updateState(StreamState.ERROR)
            StreamEngineState.addLog("ERROR: YouTube Stream Key is empty! Paste your stream key from YouTube Studio and try again.")
            postAlertNotification("Stream Stopped", "YouTube Stream Key is empty.")
            serviceScope.launch { try { StreamPreferences(applicationContext).saveWasStreaming(false) } catch (_: Exception) {} }
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            return
        }

        if (uris.isEmpty()) {
            StreamEngineState.updateState(StreamState.ERROR)
            StreamEngineState.addLog("ERROR: Playlist is empty. Add at least one H.264 MP4 video.")
            postAlertNotification("Stream Stopped", "Playlist is empty.")
            serviceScope.launch { try { StreamPreferences(applicationContext).saveWasStreaming(false) } catch (_: Exception) {} }
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            return
        }

        val endpoint = RtmpPublisher.parseEndpoint(serverUrl, streamKey)
        StreamEngineState.updateState(StreamState.CONNECTING)
        StreamEngineState.addLog("Engine ready -> ${endpoint.tcUrl} (Playlist: ${uris.size} video(s))")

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
                    if (thermalGuard) {
                        if (!thermalPaused && tempC >= 48.0f) {
                            thermalPaused = true
                            StreamEngineState.addLog("THERMAL GUARD: Pausing stream at ${tempC}°C to protect battery.")
                        } else if (thermalPaused && tempC <= 42.0f) {
                            thermalPaused = false
                            StreamEngineState.addLog("THERMAL GUARD: Cooled to ${tempC}°C. Resuming stream!")
                        }
                    } else {
                        thermalPaused = false
                    }
                } catch (_: Exception) {
                }
            }
        }

        // Hung-socket watchdog: if a TLS write blocks >15s while LIVE, force-close socket so reconnect triggers immediately
        watchdogJob = serviceScope.launch {
            while (isActive) {
                delay(5000)
                if (StreamEngineState.state.value == StreamState.LIVE) {
                    val idleMs = SystemClock.elapsedRealtime() - lastBytesSentTimestamp
                    if (idleMs > 15_000L) {
                        StreamEngineState.addLog("Watchdog: upload hung for ${idleMs / 1000}s — forcing clean reconnect...")
                        activePublisher?.close()
                        lastBytesSentTimestamp = SystemClock.elapsedRealtime()
                    }
                }
            }
        }

        streamingJob = serviceScope.launch {
            var retryAttempt = 0
            val backoffSequence = listOf(3000L, 5000L, 10000L, 15000L, 30000L)
            val maxSessionSeconds = 28800L // 8 hours
            val overallStartWallMs = SystemClock.elapsedRealtime()
            var sessionStartWallMs = overallStartWallMs
            var playlistLoopCount = 0
            var pendingDataBytesToPersist = 0L
            var lastPersistWallMs = SystemClock.elapsedRealtime()
            var lastNotifWallMs = 0L
            var lastNotificationPostMs = 0L

            while (isActive) {
                val publisher = RtmpPublisher { msg -> StreamEngineState.addLog(msg) }
                activePublisher = publisher
                var liveEnteredAtWallMs = 0L
                var lastReportedBytes = 0L

                try {
                    acquireLocks() // Renew partial wake lock periodically for multi-day 24/7 streams
                    if (!checkActiveInternet()) {
                        isNetworkAvailable = false
                        StreamEngineState.updateState(StreamState.RECONNECTING)
                        StreamEngineState.addLog("Network offline. Waiting for internet...")
                        delay(3000)
                        continue
                    } else {
                        isNetworkAvailable = true
                    }

                    if (thermalPaused) {
                        StreamEngineState.updateState(StreamState.PAUSED_THERMAL)
                        updateHighPriorityNotification("Paused: Cooling down (${StreamEngineState.batteryTemp.value}°C)")
                        delay(10000)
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
                            StreamEngineState.addLog("PAUSED: Monthly Data Cap reached (${String.format(java.util.Locale.US, "%.2f", monthlyUsedGb)} GB / $dataCapGb GB).")
                            updateHighPriorityNotification("Stream Paused: Monthly Data Cap Reached!")
                            delay(10000)
                            continue
                        }
                    }

                    val currentSessionSecs = (SystemClock.elapsedRealtime() - sessionStartWallMs) / 1000L
                    if (auto8h && currentSessionSecs >= maxSessionSeconds) {
                        StreamEngineState.updateState(StreamState.RESTARTING_8H)
                        StreamEngineState.addLog("8-Hour cycle reached. Restarting RTMPS session cleanly...")
                        updateNotification("Auto-Restarting Session (8h cycle)...")
                        delay(10000)
                        sessionStartWallMs = SystemClock.elapsedRealtime()
                    }

                    StreamEngineState.updateState(if (retryAttempt == 0) StreamState.CONNECTING else StreamState.RECONNECTING)
                    publisher.connectAndPublish(endpoint, serviceScope)

                    // Only mark LIVE after YouTube actually accepts NetStream.Publish.Start
                    StreamEngineState.updateState(StreamState.LIVE)
                    liveEnteredAtWallMs = SystemClock.elapsedRealtime()
                    lastBytesSentTimestamp = liveEnteredAtWallMs

                    var streamStartWallMs = SystemClock.elapsedRealtime()
                    var globalBaseTsMs = 0L
                    var lastAvcConfig: AvcConfig? = null
                    var lastAacHeader: ByteArray? = null
                    var metadataSent = false
                    var playableVideosInCycle = 0

                    while (isActive) {
                        val playlistIndices = if (shuffle) uris.indices.shuffled() else uris.indices.toList()
                        playableVideosInCycle = 0

                        for (playlistIndex in playlistIndices) {
                            if (!isActive || !publisher.isConnected) {
                                throw IOException(publisher.lastError ?: "Connection closed by YouTube.")
                            }

                            val currentUriStr = uris[playlistIndex]
                            val currentName = if (playlistIndex < names.size) names[playlistIndex] else "Video ${playlistIndex + 1}"
                            StreamEngineState.setCurrentVideo(currentName)
                            StreamEngineState.addLog("Loading video: $currentName")

                            val videoUri = Uri.parse(currentUriStr)
                            val videoExtractor = MediaExtractor()
                            var audioExtractor: MediaExtractor? = null

                            try {
                                contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                                    videoExtractor.setDataSource(pfd.fileDescriptor)
                                } ?: throw IOException("Cannot open video file descriptor.")

                                val videoTrackIndex = findTrack(videoExtractor, "video/")
                                if (videoTrackIndex < 0) {
                                    StreamEngineState.addLog("Skipping $currentName: no video track found.")
                                    continue
                                }

                                val videoFormat = videoExtractor.getTrackFormat(videoTrackIndex)
                                val videoMime = videoFormat.getString(MediaFormat.KEY_MIME) ?: ""
                                if (!videoMime.equals("video/avc", ignoreCase = true)) {
                                    StreamEngineState.addLog("Skipping $currentName: codec '$videoMime' unsupported. YouTube requires H.264 (video/avc) MP4.")
                                    continue
                                }

                                val avcConfig = FlvPacketizer.extractAvcConfig(videoFormat)
                                if (avcConfig == null) {
                                    StreamEngineState.addLog("Skipping $currentName: missing H.264 SPS/PPS config.")
                                    continue
                                }
                                videoExtractor.selectTrack(videoTrackIndex)

                                // Optional AAC audio track (with automatic silent AAC fallback for YouTube compatibility)
                                var audioTrackIndex = -1
                                var audioFormat: MediaFormat? = null
                                var aacHeader: ByteArray? = null
                                var silentAac: SilentAacGenerator.SilentAacData? = null
                                val candidateAudio = MediaExtractor()
                                try {
                                    contentResolver.openFileDescriptor(videoUri, "r")?.use { pfd ->
                                        candidateAudio.setDataSource(pfd.fileDescriptor)
                                    }
                                    val foundAudioIdx = findTrack(candidateAudio, "audio/")
                                    if (foundAudioIdx >= 0) {
                                        val fmt = candidateAudio.getTrackFormat(foundAudioIdx)
                                        val audioMime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                                        if (audioMime.equals("audio/mp4a-latm", ignoreCase = true)) {
                                            candidateAudio.selectTrack(foundAudioIdx)
                                            audioExtractor = candidateAudio
                                            audioTrackIndex = foundAudioIdx
                                            audioFormat = fmt
                                            aacHeader = FlvPacketizer.buildAacSequenceHeader(fmt)
                                        } else {
                                            StreamEngineState.addLog("Audio '$audioMime' unsupported; using silent AAC stream for YouTube.")
                                            candidateAudio.release()
                                        }
                                    } else {
                                        StreamEngineState.addLog("No audio track in $currentName; injecting silent AAC so YouTube stays live.")
                                        candidateAudio.release()
                                    }
                                } catch (_: Exception) {
                                    candidateAudio.release()
                                }

                                if (audioTrackIndex < 0) {
                                    silentAac = SilentAacGenerator.getOrCreate()
                                    if (silentAac != null) {
                                        aacHeader = silentAac.sequenceHeaderTag
                                    }
                                }

                                val width = readFormatNumber(videoFormat, MediaFormat.KEY_WIDTH, 854.0).toInt()
                                val height = readFormatNumber(videoFormat, MediaFormat.KEY_HEIGHT, 480.0).toInt()
                                val fps = readFormatNumber(
                                    videoFormat,
                                    MediaFormat.KEY_FRAME_RATE,
                                    if (quality.contains("30 fps")) 30.0 else 24.0
                                ).coerceIn(10.0, 60.0)
                                val videoBitrateKbps = when {
                                    quality.contains("700 kbps") -> 700.0
                                    quality.contains("1500 kbps") -> 1500.0
                                    else -> 2500.0
                                }
                                val hasAnyAudio = audioTrackIndex >= 0 || silentAac != null
                                val audioSampleRate = if (audioFormat != null) {
                                    readFormatNumber(audioFormat, MediaFormat.KEY_SAMPLE_RATE, 44100.0)
                                } else 44100.0
                                val audioChannels = if (audioFormat != null) {
                                    readFormatNumber(audioFormat, MediaFormat.KEY_CHANNEL_COUNT, 2.0).toInt()
                                } else 2

                                if (!metadataSent) {
                                    val metaPayload = FlvPacketizer.buildMetadataAmf0(
                                        width = width,
                                        height = height,
                                        fps = fps,
                                        videoBitrateKbps = videoBitrateKbps,
                                        hasAudio = hasAnyAudio,
                                        audioSampleRate = audioSampleRate,
                                        audioBitrateKbps = if (audioTrackIndex >= 0) 128.0 else 64.0,
                                        stereo = audioChannels >= 2
                                    )
                                    publisher.sendMetadata(metaPayload)
                                    metadataSent = true
                                    StreamEngineState.setStreamMeta("${width}x${height}", fps.toInt())
                                    val audioLabel = when {
                                        audioTrackIndex >= 0 -> " + AAC"
                                        silentAac != null -> " + Silent AAC"
                                        else -> " (no audio)"
                                    }
                                    StreamEngineState.addLog("LIVE on YouTube! Sending ${width}x${height} @ ${fps.toInt()}fps (H.264$audioLabel)")
                                } else {
                                    StreamEngineState.setStreamMeta("${width}x${height}", fps.toInt())
                                }

                                // Send AVC sequence header if first video or config changed
                                if (lastAvcConfig == null || !lastAvcConfig.sequenceHeaderTag.contentEquals(avcConfig.sequenceHeaderTag)) {
                                    publisher.sendVideo(avcConfig.sequenceHeaderTag, globalBaseTsMs)
                                    lastAvcConfig = avcConfig
                                }
                                // Send AAC sequence header if available and changed
                                if (aacHeader != null && (lastAacHeader == null || !lastAacHeader.contentEquals(aacHeader))) {
                                    publisher.sendAudio(aacHeader, globalBaseTsMs)
                                    lastAacHeader = aacHeader
                                }

                                val maxVideoBuf = readFormatNumber(videoFormat, MediaFormat.KEY_MAX_INPUT_SIZE, (1024 * 1024).toDouble())
                                    .toInt()
                                    .coerceAtLeast(1024 * 1024)
                                val videoBuffer = ByteBuffer.allocate(maxVideoBuf)
                                val audioBuffer = ByteBuffer.allocate(128 * 1024)

                                val videoStartUs = videoExtractor.sampleTime.coerceAtLeast(0L)
                                val audioStartUs = audioExtractor?.sampleTime?.takeIf { it >= 0L } ?: videoStartUs
                                val mediaOriginUs = minOf(videoStartUs, audioStartUs)
                                var lastSentTsMs = globalBaseTsMs
                                var nextSilentAudioTsMs = globalBaseTsMs
                                val frameStepMs = (1000.0 / fps).toLong().coerceAtLeast(16L)
                                var videoFramesSent = 0L
                                var audioFramesSent = 0L
                                var lastHealthLogWallMs = SystemClock.elapsedRealtime()

                                var videoDone = false
                                var audioDone = audioExtractor == null
                                var needFirstKeyframe = lastAvcConfig == avcConfig
                                var skippedForKeyframe = 0
                                var lastBitrateSampleWallMs = SystemClock.elapsedRealtime()
                                var bytesAtLastBitrateSample = publisher.totalBytesWritten
                                var totalVideoFrames = StreamEngineState.videoFramesSent.value
                                var totalAudioFrames = StreamEngineState.audioFramesSent.value

                                while (isActive && (!videoDone || !audioDone)) {
                                    if (!publisher.isConnected) {
                                        throw IOException(publisher.lastError ?: "YouTube closed the RTMPS connection.")
                                    }
                                    if (!isNetworkAvailable) {
                                        throw IOException("Network connection lost.")
                                    }
                                    if (thermalPaused) {
                                        StreamEngineState.addLog("Pausing active stream for battery cooldown...")
                                        break
                                    }
                                    if (skipNextRequested) {
                                        skipNextRequested = false
                                        StreamEngineState.addLog("Skipped $currentName.")
                                        break
                                    }

                                    // Check 8-hour session limit
                                    val nowWallMs = SystemClock.elapsedRealtime()
                                    val sessionElapsedSecs = (nowWallMs - sessionStartWallMs) / 1000L
                                    if (auto8h && sessionElapsedSecs >= maxSessionSeconds) {
                                        StreamEngineState.addLog("8-hour limit reached mid-video. Restarting cleanly...")
                                        break
                                    }

                                    // Stall watchdog (12 seconds without any bytes successfully flushed)
                                    if (nowWallMs - lastBytesSentTimestamp > 12_000L) {
                                        throw IOException("RTMPS upload stalled for 12s.")
                                    }

                                    val vTimeUs = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                                    val aTimeUs = if (!audioDone && audioExtractor != null) audioExtractor.sampleTime else Long.MAX_VALUE

                                    if (vTimeUs < 0L && !videoDone) videoDone = true
                                    if (aTimeUs < 0L && !audioDone) audioDone = true
                                    if (videoDone && audioDone) break

                                    val sendVideoNext = !videoDone && (audioDone || vTimeUs <= aTimeUs)
                                    val currentSampleUs = if (sendVideoNext) vTimeUs else aTimeUs
                                    val relMs = ((currentSampleUs - mediaOriginUs) / 1000L).coerceAtLeast(0L)
                                    val rawPacketTsMs = globalBaseTsMs + relMs
                                    val packetTsMs = if (rawPacketTsMs < lastSentTsMs - 500L) lastSentTsMs else rawPacketTsMs

                                    // Real-time monotonic pacing so YouTube receives smooth live frames
                                    val targetWallMs = streamStartWallMs + packetTsMs
                                    val waitMs = targetWallMs - SystemClock.elapsedRealtime()
                                    if (waitMs > 0L) {
                                        delay(waitMs.coerceAtMost(2000L))
                                    } else if (waitMs < -2500L) {
                                        // Re-anchor clock after network/CPU stall to avoid burst disconnect
                                        streamStartWallMs = SystemClock.elapsedRealtime() - packetTsMs
                                    }

                                    // Inject silent AAC frames on schedule if source video has no audio track
                                    if (silentAac != null) {
                                        while (nextSilentAudioTsMs <= packetTsMs && isActive && publisher.isConnected) {
                                            publisher.sendAudio(silentAac.frameTag, nextSilentAudioTsMs)
                                            audioFramesSent++
                                            nextSilentAudioTsMs += silentAac.frameDurationMs
                                            lastBytesSentTimestamp = SystemClock.elapsedRealtime()
                                        }
                                    }

                                    if (sendVideoNext) {
                                        videoBuffer.clear()
                                        val size = videoExtractor.readSampleData(videoBuffer, 0)
                                        if (size < 0) {
                                            videoDone = true
                                        } else {
                                            val isKey = (videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                                            if (needFirstKeyframe && !isKey && skippedForKeyframe < 90) {
                                                skippedForKeyframe++
                                            } else {
                                                if (needFirstKeyframe) {
                                                    needFirstKeyframe = false
                                                    if (isKey) {
                                                        StreamEngineState.addLog("IDR keyframe aligned for YouTube ingest.")
                                                    } else {
                                                        StreamEngineState.addLog("Warning: no IDR keyframe found in first 90 frames of $currentName.")
                                                    }
                                                }
                                                val tag = FlvPacketizer.buildAvcFrameTag(videoBuffer.array(), size, isKey, 0)
                                                if (tag != null) {
                                                    publisher.sendVideo(tag, packetTsMs)
                                                    videoFramesSent++
                                                    lastBytesSentTimestamp = SystemClock.elapsedRealtime()
                                                    if (packetTsMs > lastSentTsMs) lastSentTsMs = packetTsMs
                                                }
                                            }
                                            if (!videoExtractor.advance()) {
                                                videoDone = true
                                            }
                                        }
                                    } else if (audioExtractor != null) {
                                        audioBuffer.clear()
                                        val size = audioExtractor.readSampleData(audioBuffer, 0)
                                        if (size < 0) {
                                            audioDone = true
                                        } else {
                                            val tag = FlvPacketizer.buildAacFrameTag(audioBuffer.array(), size)
                                            if (tag != null) {
                                                publisher.sendAudio(tag, packetTsMs)
                                                audioFramesSent++
                                                lastBytesSentTimestamp = SystemClock.elapsedRealtime()
                                                if (packetTsMs > lastSentTsMs) lastSentTsMs = packetTsMs
                                            }
                                            if (!audioExtractor.advance()) {
                                                audioDone = true
                                            }
                                        }
                                    }

                                    // Update real byte counters & throttle disk/notification writes
                                    val totalNow = publisher.totalBytesWritten
                                    val deltaBytes = totalNow - lastReportedBytes
                                    if (deltaBytes > 0L) {
                                        lastReportedBytes = totalNow
                                        StreamEngineState.addSessionBytes(deltaBytes)
                                        pendingDataBytesToPersist += deltaBytes
                                    }

                                    val tickMs = SystemClock.elapsedRealtime()
                                    if (tickMs - lastPersistWallMs >= 5000L && pendingDataBytesToPersist > 0L) {
                                        val toFlush = pendingDataBytesToPersist
                                        pendingDataBytesToPersist = 0L
                                        lastPersistWallMs = tickMs
                                        prefs.addDataUsed(toFlush)
                                    }

                                    if (tickMs - lastHealthLogWallMs >= 5000L) {
                                        lastHealthLogWallMs = tickMs
                                        StreamEngineState.addLog("Live health: ${formatBytes(StreamEngineState.sessionBytes.value)} sent | V:$videoFramesSent A:$audioFramesSent frames")
                                    }

                                    if (tickMs - lastNotifWallMs >= 1000L) {
                                        lastNotifWallMs = tickMs
                                        val elapsedTotal = (tickMs - overallStartWallMs) / 1000L
                                        val sessSecs = (tickMs - sessionStartWallMs) / 1000L
                                        StreamEngineState.setElapsed(elapsedTotal)
                                        StreamEngineState.setRestartCountdown((maxSessionSeconds - sessSecs).coerceAtLeast(0L))
                                        StreamEngineState.setFrameCounters(totalVideoFrames + videoFramesSent, totalAudioFrames + audioFramesSent)

                                        val sampleWindowMs = tickMs - lastBitrateSampleWallMs
                                        if (sampleWindowMs >= 1000L) {
                                            val deltaBits = (totalNow - bytesAtLastBitrateSample).coerceAtLeast(0L) * 8L
                                            val kbps = ((deltaBits.toDouble() / sampleWindowMs.toDouble())).toInt()
                                            StreamEngineState.setBitrateSample(kbps)
                                            lastBitrateSampleWallMs = tickMs
                                            bytesAtLastBitrateSample = totalNow
                                        }
                                        // Update notification cleanly every 5 seconds to avoid OEM notification rate-limit kills
                                        if (tickMs - lastNotificationPostMs >= 5000L) {
                                            lastNotificationPostMs = tickMs
                                            updateNotification("Live: ${StreamEngineState.currentBitrateKbps.value} kbps | Loop #${StreamEngineState.loopCount.value} | ${formatBytes(StreamEngineState.sessionBytes.value)}")
                                        }
                                    }
                                }

                                StreamEngineState.setFrameCounters(totalVideoFrames + videoFramesSent, totalAudioFrames + audioFramesSent)
                                globalBaseTsMs = lastSentTsMs + frameStepMs
                                playableVideosInCycle++
                                StreamEngineState.addLog("Finished $currentName. Advancing seamlessly...")

                                if (thermalPaused) break
                                val sessCheckSecs = (SystemClock.elapsedRealtime() - sessionStartWallMs) / 1000L
                                if (auto8h && sessCheckSecs >= maxSessionSeconds) break

                            } finally {
                                try { videoExtractor.release() } catch (_: Exception) {}
                                try { audioExtractor?.release() } catch (_: Exception) {}
                            }
                        }

                        if (playableVideosInCycle == 0) {
                            publisher.close()
                            userRequestedStop = true
                            recordStopReason("No compatible H.264 MP4 videos in playlist")
                            prefs.saveWasStreaming(false)
                            releaseLocks()
                            StreamEngineState.updateState(StreamState.ERROR)
                            StreamEngineState.addLog("ERROR: No playable H.264 (video/avc) MP4 videos found in playlist!")
                            postAlertNotification("Stream Stopped", "No compatible H.264 MP4 videos found in playlist.")
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            return@launch
                        }

                        val sessAfterCycle = (SystemClock.elapsedRealtime() - sessionStartWallMs) / 1000L
                        if (auto8h && sessAfterCycle >= maxSessionSeconds) {
                            break
                        }

                        if (infinite) {
                            playlistLoopCount++
                            StreamEngineState.setLoopCount(playlistLoopCount)
                            StreamEngineState.addLog("Completed playlist loop #$playlistLoopCount. Restarting seamlessly...")
                        } else {
                            StreamEngineState.addLog("Playlist finished (Infinite Loop is off). Stopping stream.")
                            prefs.saveWasStreaming(false)
                            publisher.close()
                            StreamEngineState.updateState(StreamState.IDLE)
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                            return@launch
                        }
                    }

                    publisher.close()
                    if (pendingDataBytesToPersist > 0L) {
                        prefs.addDataUsed(pendingDataBytesToPersist)
                        pendingDataBytesToPersist = 0L
                    }

                } catch (ce: CancellationException) {
                    publisher.close()
                    throw ce
                } catch (e: Exception) {
                    val errMsg = publisher.lastError ?: e.message ?: e::class.java.simpleName
                    publisher.close()

                    if (pendingDataBytesToPersist > 0L) {
                        try { prefs.addDataUsed(pendingDataBytesToPersist) } catch (_: Exception) {}
                        pendingDataBytesToPersist = 0L
                    }

                    // Only reset backoff if the stream stayed live cleanly for > 15 seconds
                    if (liveEnteredAtWallMs > 0L && (SystemClock.elapsedRealtime() - liveEnteredAtWallMs) > 15_000L) {
                        retryAttempt = 0
                    }

                    // Stop retrying immediately if YouTube explicitly rejected the stream key
                    if (errMsg.contains("BadName", ignoreCase = true) ||
                        errMsg.contains("Rejected", ignoreCase = true) ||
                        errMsg.contains("Stream Key is empty", ignoreCase = true)
                    ) {
                        userRequestedStop = true
                        recordStopReason("YouTube rejected stream key: $errMsg")
                        prefs.saveWasStreaming(false)
                        releaseLocks()
                        StreamEngineState.updateState(StreamState.ERROR)
                        StreamEngineState.addLog("STREAM REJECTED: $errMsg. Check your YouTube Stream Key and Server URL.")
                        postAlertNotification("Stream Rejected by YouTube", errMsg)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        return@launch
                    }

                    retryAttempt++
                    StreamEngineState.incrementReconnect()
                    StreamEngineState.updateState(StreamState.RECONNECTING)
                    val backoffIndex = (retryAttempt - 1).coerceIn(0, backoffSequence.size - 1)
                    val currentBackoff = backoffSequence[backoffIndex]
                    StreamEngineState.addLog("Disconnected: $errMsg. Retrying in ${currentBackoff / 1000}s (Attempt $retryAttempt)...")
                    updateNotification("Reconnecting in ${currentBackoff / 1000}s (Attempt $retryAttempt)...")
                    delay(currentBackoff)
                }
            }
        }
    }

    private fun readFormatNumber(format: MediaFormat, key: String, fallback: Double): Double {
        if (!format.containsKey(key)) return fallback
        return try {
            format.getInteger(key).toDouble()
        } catch (_: Exception) {
            try {
                format.getFloat(key).toDouble()
            } catch (_: Exception) {
                try {
                    format.getLong(key).toDouble()
                } catch (_: Exception) {
                    fallback
                }
            }
        }
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith(mimePrefix)) {
                return i
            }
        }
        return -1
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

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb > 1024) {
            String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(java.util.Locale.US, "%.1f MB", mb)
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

        val skipIntent = Intent(this, StreamingForegroundService::class.java).apply { action = ACTION_SKIP_NEXT }
        val skipPi = PendingIntent.getService(this, 1, skipIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPi = PendingIntent.getActivity(this, 0, mainIntent, PendingIntent.FLAG_IMMUTABLE)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LoopStream Pro 24/7 Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_slideshow)
            .setContentIntent(mainPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(priority == NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setPriority(priority)
            .addAction(android.R.drawable.ic_media_next, "Next", skipPi)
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

    private fun postAlertNotification(title: String, text: String) {
        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPi = PendingIntent.getActivity(this, 2, mainIntent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentIntent(mainPi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java)?.notify(ALERT_NOTIFICATION_ID, notification)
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

    private fun stopStreaming(byUser: Boolean) {
        streamingJob?.cancel()
        telemetryJob?.cancel()
        watchdogJob?.cancel()
        activePublisher?.close()
        activePublisher = null
        serviceJob.cancelChildren()
        releaseLocks()
        StreamEngineState.updateState(StreamState.IDLE)
        if (byUser) {
            StreamEngineState.addLog("Streaming service stopped by user.")
        } else {
            StreamEngineState.addLog("Streaming service interrupted by system.")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        try {
            if (networkCallback != null) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(networkCallback!!)
            }
        } catch (_: Exception) {
        }
        if (!userRequestedStop && StreamEngineState.state.value != StreamState.IDLE && StreamEngineState.state.value != StreamState.ERROR) {
            recordStopReason("Service destroyed by Android OS (auto-resume scheduled)")
            scheduleRestartIfNeeded()
        }
        stopStreaming(byUser = userRequestedStop)
        serviceJob.cancel()
        super.onDestroy()
    }
}
