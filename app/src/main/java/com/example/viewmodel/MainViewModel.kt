package com.example.viewmodel

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.GuardianAutoAction
import com.example.ai.GuardianChatMessage
import com.example.ai.GuardianDiagnosis
import com.example.ai.StreamGuardianAi
import com.example.ai.ensureFirebaseInitialized
import com.example.data.AppSigningInfo
import com.example.data.GoogleYouTubeAuthHelper
import com.example.data.StreamPreferences
import com.example.data.YouTubeApiClient
import com.example.data.YouTubeAuthOutcome
import com.example.service.StreamEngineState
import com.example.service.StreamState
import com.example.service.StreamingForegroundService
import com.example.service.VideoInspector
import com.example.service.VideoMeta
import com.google.android.gms.auth.api.identity.Identity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val VM_TAG = "MainViewModel"
private const val AUTO_DIAGNOSIS_COOLDOWN_MS = 60_000L
private const val AUTO_RESTART_COOLDOWN_MS = 30_000L

sealed interface AiDiagnosisUiState {
    data object Idle : AiDiagnosisUiState
    data object Loading : AiDiagnosisUiState
    data class Success(val diagnosis: GuardianDiagnosis) : AiDiagnosisUiState
    data class Error(val message: String) : AiDiagnosisUiState
}

sealed interface AiChatUiState {
    data object Idle : AiChatUiState
    data object Loading : AiChatUiState
    data class Streaming(val text: String) : AiChatUiState
    data class Error(val message: String) : AiChatUiState
}

data class PlaylistItem(
    val uri: String,
    val name: String,
    val meta: VideoMeta = VideoMeta()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = StreamPreferences(application)

    private val _serverUrl = MutableStateFlow("rtmps://a.rtmps.youtube.com/live2")
    val serverUrl: StateFlow<String> = _serverUrl.asStateFlow()

    private val _streamKey = MutableStateFlow("")
    val streamKey: StateFlow<String> = _streamKey.asStateFlow()

    private val _broadcastTitle = MutableStateFlow("LoopStream Pro 24/7 Live")
    val broadcastTitle: StateFlow<String> = _broadcastTitle.asStateFlow()

    private val _broadcastPrivacy = MutableStateFlow("public")
    val broadcastPrivacy: StateFlow<String> = _broadcastPrivacy.asStateFlow()

    val quality: StateFlow<String> = prefs.qualityFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "480p Quiz / Data Saver (700 kbps, 24 fps)")
    val infiniteLoop: StateFlow<Boolean> = prefs.infiniteLoopFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val shuffle: StateFlow<Boolean> = prefs.shuffleFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val autoRestart8h: StateFlow<Boolean> = prefs.autoRestart8hFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val thermalGuardEnabled: StateFlow<Boolean> = prefs.thermalGuardEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val dataCapEnabled: StateFlow<Boolean> = prefs.dataCapEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val dataCapLimitGb: StateFlow<Float> = prefs.dataCapLimitGbFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 270.0f)
    val dailyDataUsedBytes: StateFlow<Long> = prefs.dailyDataUsedBytesFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val monthlyDataUsedBytes: StateFlow<Long> = prefs.monthlyDataUsedBytesFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val quietHoursEnabled: StateFlow<Boolean> = prefs.quietHoursEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val quietStartHour: StateFlow<Int> = prefs.quietStartHourFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1)
    val quietStartMinute: StateFlow<Int> = prefs.quietStartMinuteFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val quietEndHour: StateFlow<Int> = prefs.quietEndHourFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 7)
    val quietEndMinute: StateFlow<Int> = prefs.quietEndMinuteFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val connectedEmail: StateFlow<String> = prefs.connectedEmailFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val connectedDisplayName: StateFlow<String> = prefs.connectedDisplayNameFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val youtubeChannelId: StateFlow<String> = prefs.youtubeChannelIdFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val youtubeChannelTitle: StateFlow<String> = prefs.youtubeChannelTitleFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val youtubeChannelHandle: StateFlow<String> = prefs.youtubeChannelHandleFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val youtubeSubscriberCount: StateFlow<String> = prefs.youtubeSubscriberCountFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val youtubeBroadcastId: StateFlow<String> = prefs.youtubeBroadcastIdFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val youtubeWatchUrl: StateFlow<String> = prefs.youtubeWatchUrlFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val aiAutoHealEnabled: StateFlow<Boolean> = prefs.aiAutoHealFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    private val _aiDiagnosisState = MutableStateFlow<AiDiagnosisUiState>(AiDiagnosisUiState.Idle)
    val aiDiagnosisState: StateFlow<AiDiagnosisUiState> = _aiDiagnosisState.asStateFlow()

    private val _aiChatMessages = MutableStateFlow<List<GuardianChatMessage>>(emptyList())
    val aiChatMessages: StateFlow<List<GuardianChatMessage>> = _aiChatMessages.asStateFlow()

    private val _aiChatState = MutableStateFlow<AiChatUiState>(AiChatUiState.Idle)
    val aiChatState: StateFlow<AiChatUiState> = _aiChatState.asStateFlow()

    private val _lastAutoFixApplied = MutableStateFlow<String?>(null)
    val lastAutoFixApplied: StateFlow<String?> = _lastAutoFixApplied.asStateFlow()

    private val _signingSha1 = MutableStateFlow(AppSigningInfo.getSigningSha1(application))
    val signingSha1: StateFlow<String> = _signingSha1.asStateFlow()

    private var lastAutoDiagnosisMs = 0L
    private var lastAutoRestartMs = 0L
    private var lastObservedReconnectBucket = 0

    private val _authLoading = MutableStateFlow(false)
    val authLoading: StateFlow<Boolean> = _authLoading.asStateFlow()

    private val _authMessage = MutableStateFlow<String?>(null)
    val authMessage: StateFlow<String?> = _authMessage.asStateFlow()

    private val _youtubeLiveStatus = MutableStateFlow("")
    val youtubeLiveStatus: StateFlow<String> = _youtubeLiveStatus.asStateFlow()

    private val _youtubeConcurrentViewers = MutableStateFlow("0")
    val youtubeConcurrentViewers: StateFlow<String> = _youtubeConcurrentViewers.asStateFlow()

    private val _youtubeStatusChecking = MutableStateFlow(false)
    val youtubeStatusChecking: StateFlow<Boolean> = _youtubeStatusChecking.asStateFlow()

    private var startingStream = false

    private val _playlistItems = MutableStateFlow<List<PlaylistItem>>(emptyList())
    val playlistItems: StateFlow<List<PlaylistItem>> = _playlistItems.asStateFlow()

    val streamState: StateFlow<StreamState> = StreamEngineState.state
    val loopCount: StateFlow<Int> = StreamEngineState.loopCount
    val elapsedSeconds: StateFlow<Long> = StreamEngineState.elapsedSeconds
    val restartCountdown: StateFlow<Long> = StreamEngineState.restartCountdown
    val currentVideoName: StateFlow<String> = StreamEngineState.currentVideoName
    val reconnectCount: StateFlow<Int> = StreamEngineState.reconnectCount
    val sessionBytes: StateFlow<Long> = StreamEngineState.sessionBytes
    val currentBitrateKbps: StateFlow<Int> = StreamEngineState.currentBitrateKbps
    val bitrateHistory: StateFlow<List<Float>> = StreamEngineState.bitrateHistory
    val videoFramesSent: StateFlow<Long> = StreamEngineState.videoFramesSent
    val audioFramesSent: StateFlow<Long> = StreamEngineState.audioFramesSent
    val streamResolution: StateFlow<String> = StreamEngineState.streamResolution
    val streamFps: StateFlow<Int> = StreamEngineState.streamFps
    val batteryTemp: StateFlow<Float> = StreamEngineState.batteryTemp
    val batteryPct: StateFlow<Int> = StreamEngineState.batteryPct
    val logs: StateFlow<List<String>> = StreamEngineState.logs

    init {
        refreshBatterySnapshot()
        StreamEngineState.addLog("APK SHA-1: ${_signingSha1.value}")

        viewModelScope.launch {
            val lastStop = try { prefs.lastStopReasonFlow.first() } catch (_: Exception) { "" }
            if (lastStop.isNotBlank()) {
                StreamEngineState.addLog("Last session stop: $lastStop")
            }
            _serverUrl.value = prefs.serverUrlFlow.first()
            _streamKey.value = prefs.streamKeyFlow.first()
            _broadcastTitle.value = prefs.broadcastTitleFlow.first()
            _broadcastPrivacy.value = prefs.broadcastPrivacyFlow.first()

            val uris = prefs.playlistUrisFlow.first()
            val names = prefs.playlistNamesFlow.first()
            val metas = prefs.playlistMetaFlow.first()
            val items = mutableListOf<PlaylistItem>()
            for (i in uris.indices) {
                if (i < names.size) {
                    val meta = if (i < metas.size) VideoMeta.decode(metas[i]) else VideoMeta()
                    items.add(PlaylistItem(uris[i], names[i], meta))
                }
            }
            _playlistItems.value = items

            // Inspect any saved items missing metadata
            items.forEachIndexed { idx, item ->
                if (!item.meta.inspected) {
                    launch { inspectAndUpdateItem(idx, item.uri) }
                }
            }
        }

        // Auto-Heal observer: trigger AI scan on fatal ERROR or every 3rd reconnect (cooldown-guarded)
        viewModelScope.launch {
            StreamEngineState.state.collect { st ->
                if (st == StreamState.ERROR && aiAutoHealEnabled.value) {
                    maybeTriggerAutoHeal("Stream entered ERROR state")
                }
            }
        }
        viewModelScope.launch {
            StreamEngineState.reconnectCount.collect { count ->
                val bucket = count / 3
                if (count >= 3 && bucket > lastObservedReconnectBucket && aiAutoHealEnabled.value) {
                    lastObservedReconnectBucket = bucket
                    maybeTriggerAutoHeal("Stream reconnected $count times")
                } else if (count == 0) {
                    lastObservedReconnectBucket = 0
                }
            }
        }
    }

    private fun maybeTriggerAutoHeal(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastAutoDiagnosisMs < AUTO_DIAGNOSIS_COOLDOWN_MS) return
        if (_aiDiagnosisState.value is AiDiagnosisUiState.Loading) return
        lastAutoDiagnosisMs = now
        StreamEngineState.addLog("AI Guardian triggered auto-scan: $reason")
        runAiDiagnosis(applyAutoFix = true)
    }

    private fun refreshBatterySnapshot() {
        try {
            val intent = getApplication<Application>().registerReceiver(
                null,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            )
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
                val tempC = if (tempTenths > 0) tempTenths / 10f else 0f
                StreamEngineState.setBatteryInfo(tempC, pct)
            }
        } catch (_: Exception) {
        }
    }

    fun updateServerUrl(url: String) {
        _serverUrl.value = url
        viewModelScope.launch { prefs.saveServerUrl(url) }
    }

    fun updateStreamKey(key: String) {
        _streamKey.value = key
        viewModelScope.launch { prefs.saveStreamKey(key) }
    }

    fun updateBroadcastTitle(title: String) {
        _broadcastTitle.value = title
        viewModelScope.launch { prefs.saveBroadcastSettings(title.ifBlank { "LoopStream Pro 24/7 Live" }, _broadcastPrivacy.value) }
    }

    fun updateBroadcastPrivacy(privacy: String) {
        _broadcastPrivacy.value = privacy
        viewModelScope.launch { prefs.saveBroadcastSettings(_broadcastTitle.value.ifBlank { "LoopStream Pro 24/7 Live" }, privacy) }
    }

    fun updateQuality(q: String) { viewModelScope.launch { prefs.saveQuality(q) } }
    fun updateInfiniteLoop(enabled: Boolean) { viewModelScope.launch { prefs.saveInfiniteLoop(enabled) } }
    fun updateShuffle(enabled: Boolean) { viewModelScope.launch { prefs.saveShuffle(enabled) } }
    fun updateAutoRestart8h(enabled: Boolean) { viewModelScope.launch { prefs.saveAutoRestart8h(enabled) } }
    fun updateThermalGuardEnabled(enabled: Boolean) { viewModelScope.launch { prefs.saveThermalGuardEnabled(enabled) } }
    fun updateDataCapEnabled(enabled: Boolean) { viewModelScope.launch { prefs.saveDataCapEnabled(enabled) } }
    fun updateAiAutoHealEnabled(enabled: Boolean) { viewModelScope.launch { prefs.saveAiAutoHealEnabled(enabled) } }

    fun updateDataCapLimitGb(limit: Float) {
        if (limit > 0f) {
            viewModelScope.launch { prefs.saveDataCapLimitGb(limit) }
        }
    }

    fun resetDailyCounter() {
        viewModelScope.launch {
            prefs.resetDailyData()
            StreamEngineState.addLog("Daily data usage counter reset to zero.")
        }
    }

    fun resetMonthlyCounter() {
        viewModelScope.launch {
            prefs.resetMonthlyData()
            StreamEngineState.addLog("Monthly data usage counter reset to zero.")
        }
    }

    fun resetCounters() {
        viewModelScope.launch {
            prefs.resetDailyData()
            prefs.resetMonthlyData()
            StreamEngineState.addLog("Daily & monthly data counters reset to zero.")
        }
    }

    fun clearLogs() {
        StreamEngineState.clearLogs()
        StreamEngineState.addLog("Console cleared.")
    }

    fun updateQuietHours(enabled: Boolean, startH: Int, startM: Int, endH: Int, endM: Int) {
        viewModelScope.launch { prefs.saveQuietHours(enabled, startH, startM, endH, endM) }
    }

    fun addVideos(newUris: List<Uri>) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val currentList = _playlistItems.value.toMutableList()
            val addedPairs = mutableListOf<Pair<Int, String>>()
            for (uri in newUris) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {
                }
                var name = uri.lastPathSegment ?: "Video"
                try {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (cursor.moveToFirst() && nameIndex != -1) {
                            name = cursor.getString(nameIndex)
                        }
                    }
                } catch (_: Exception) {
                }
                val newIdx = currentList.size
                currentList.add(PlaylistItem(uri.toString(), name))
                addedPairs.add(newIdx to uri.toString())
            }
            _playlistItems.value = currentList
            saveCurrentPlaylist()
            addedPairs.forEach { (idx, uriStr) ->
                launch { inspectAndUpdateItem(idx, uriStr) }
            }
        }
    }

    private suspend fun inspectAndUpdateItem(index: Int, uriString: String) {
        val meta = VideoInspector.inspect(getApplication(), uriString)
        val current = _playlistItems.value.toMutableList()
        val targetIndex = when {
            index in current.indices && current[index].uri == uriString -> index
            else -> current.indexOfFirst { it.uri == uriString && !it.meta.inspected }
        }
        if (targetIndex in current.indices) {
            current[targetIndex] = current[targetIndex].copy(meta = meta)
            _playlistItems.value = current
            saveCurrentPlaylist()
        }
    }

    fun removeVideo(index: Int) {
        viewModelScope.launch {
            val currentList = _playlistItems.value.toMutableList()
            if (index in currentList.indices) {
                currentList.removeAt(index)
                _playlistItems.value = currentList
                saveCurrentPlaylist()
            }
        }
    }

    fun moveVideoUp(index: Int) {
        viewModelScope.launch {
            val currentList = _playlistItems.value.toMutableList()
            if (index > 0 && index < currentList.size) {
                val item = currentList.removeAt(index)
                currentList.add(index - 1, item)
                _playlistItems.value = currentList
                saveCurrentPlaylist()
            }
        }
    }

    fun moveVideoDown(index: Int) {
        viewModelScope.launch {
            val currentList = _playlistItems.value.toMutableList()
            if (index >= 0 && index < currentList.size - 1) {
                val item = currentList.removeAt(index)
                currentList.add(index + 1, item)
                _playlistItems.value = currentList
                saveCurrentPlaylist()
            }
        }
    }

    fun clearPlaylist() {
        viewModelScope.launch {
            _playlistItems.value = emptyList()
            saveCurrentPlaylist()
            StreamEngineState.addLog("Playlist cleared.")
        }
    }

    private suspend fun saveCurrentPlaylist() {
        val items = _playlistItems.value
        prefs.savePlaylist(
            uris = items.map { it.uri },
            names = items.map { it.name },
            metas = items.map { it.meta.encode() }
        )
    }

    fun testConnection() {
        viewModelScope.launch {
            val endpoint = com.example.service.RtmpPublisher.parseEndpoint(serverUrl.value, streamKey.value)
            val startMs = System.currentTimeMillis()
            StreamEngineState.addLog("Testing ${if (endpoint.useTls) "RTMPS" else "RTMP"} endpoint ${endpoint.host}:${endpoint.port}...")
            val result = withContext(Dispatchers.IO) {
                try {
                    val socket = if (endpoint.useTls) {
                        val factory = javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory
                        val ssl = factory.createSocket() as javax.net.ssl.SSLSocket
                        try {
                            val params = ssl.sslParameters
                            params.serverNames = listOf(javax.net.ssl.SNIHostName(endpoint.host))
                            ssl.sslParameters = params
                        } catch (_: Exception) {
                        }
                        ssl.connect(java.net.InetSocketAddress(endpoint.host, endpoint.port), 6000)
                        ssl.startHandshake()
                        ssl
                    } else {
                        java.net.Socket().apply {
                            connect(java.net.InetSocketAddress(endpoint.host, endpoint.port), 6000)
                        }
                    }
                    socket.close()
                    null
                } catch (e: Exception) {
                    e.message ?: e::class.java.simpleName
                }
            }
            val rttMs = System.currentTimeMillis() - startMs
            if (result == null) {
                StreamEngineState.addLog("Connection test SUCCESS: ${endpoint.host}:${endpoint.port} reachable (${rttMs} ms).")
            } else {
                StreamEngineState.addLog("Connection test FAILED: $result")
            }
        }
    }

    fun skipNextVideo() {
        val context = getApplication<Application>()
        val intent = Intent(context, StreamingForegroundService::class.java).apply {
            action = StreamingForegroundService.ACTION_SKIP_NEXT
        }
        context.startService(intent)
    }

    fun startStream() {
        if (startingStream) return
        val context = getApplication<Application>()
        val uris = _playlistItems.value.map { it.uri }
        val names = _playlistItems.value.map { it.name }

        if (uris.isEmpty()) {
            StreamEngineState.addLog("Cannot start stream: Playlist is empty.")
            Toast.makeText(context, "Add at least 1 video in the Playlist tab first.", Toast.LENGTH_SHORT).show()
            return
        }

        if (connectedEmail.value.isNotBlank()) {
            startingStream = true
            viewModelScope.launch {
                try {
                    val silentToken = GoogleYouTubeAuthHelper.tryGetSilentAccessToken(context)
                    if (silentToken != null) {
                        StreamEngineState.addLog("Preparing auto-start YouTube Live broadcast...")
                        try {
                            val title = _broadcastTitle.value.ifBlank { "LoopStream Pro 24/7 Live" }
                            val privacy = _broadcastPrivacy.value.ifBlank { "public" }
                            val broadcast = YouTubeApiClient.ensureAutoStartLiveBroadcast(silentToken, title, privacy)
                            prefs.saveBroadcastInfo(broadcast.broadcastId, broadcast.watchUrl)
                            _serverUrl.value = broadcast.ingestionAddress
                            _streamKey.value = broadcast.streamKey
                            _youtubeLiveStatus.value = broadcast.lifeCycleStatus
                            prefs.saveServerUrl(broadcast.ingestionAddress)
                            prefs.saveStreamKey(broadcast.streamKey)
                            StreamEngineState.addLog("YouTube Live READY (${broadcast.lifeCycleStatus}, $privacy): ${broadcast.watchUrl}")
                        } catch (e: Exception) {
                            StreamEngineState.addLog("Auto-broadcast check skipped: ${e.message}")
                        }
                    }
                    launchStreamingService(uris, names)
                } finally {
                    startingStream = false
                }
            }
        } else {
            launchStreamingService(uris, names)
        }
    }

    private fun launchStreamingService(uris: List<String>, names: List<String>) {
        val context = getApplication<Application>()
        if (_streamKey.value.isBlank()) {
            StreamEngineState.addLog("Cannot start stream: Enter your YouTube Stream Key or tap Sync / Create Live first.")
            Toast.makeText(context, "Enter your YouTube Stream Key or connect Google first.", Toast.LENGTH_SHORT).show()
            return
        }

        val intent = Intent(context, StreamingForegroundService::class.java).apply {
            action = StreamingForegroundService.ACTION_START
            putExtra(StreamingForegroundService.EXTRA_URL, _serverUrl.value.trim())
            putExtra(StreamingForegroundService.EXTRA_KEY, _streamKey.value.trim())
            putExtra(StreamingForegroundService.EXTRA_QUALITY, quality.value)
            putExtra(StreamingForegroundService.EXTRA_INFINITE, infiniteLoop.value)
            putExtra(StreamingForegroundService.EXTRA_SHUFFLE, shuffle.value)
            putExtra(StreamingForegroundService.EXTRA_AUTO_8H, autoRestart8h.value)
            putExtra(StreamingForegroundService.EXTRA_DATA_CAP_ENABLED, dataCapEnabled.value)
            putExtra(StreamingForegroundService.EXTRA_DATA_CAP_GB, dataCapLimitGb.value)
            putExtra(StreamingForegroundService.EXTRA_QUIET_ENABLED, quietHoursEnabled.value)
            putExtra(StreamingForegroundService.EXTRA_QUIET_START_H, quietStartHour.value)
            putExtra(StreamingForegroundService.EXTRA_QUIET_START_M, quietStartMinute.value)
            putExtra(StreamingForegroundService.EXTRA_QUIET_END_H, quietEndHour.value)
            putExtra(StreamingForegroundService.EXTRA_QUIET_END_M, quietEndMinute.value)
            putExtra(StreamingForegroundService.EXTRA_THERMAL_GUARD, thermalGuardEnabled.value)
            putStringArrayListExtra(StreamingForegroundService.EXTRA_URIS, ArrayList(uris))
            putStringArrayListExtra(StreamingForegroundService.EXTRA_NAMES, ArrayList(names))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun stopStream() {
        val context = getApplication<Application>()
        val intent = Intent(context, StreamingForegroundService::class.java).apply {
            action = StreamingForegroundService.ACTION_STOP
        }
        context.startService(intent)
    }

    fun connectGoogleAccount(
        activity: Activity,
        onNeedsConsent: (PendingIntent) -> Unit
    ) {
        if (_authLoading.value) return
        viewModelScope.launch {
            _authLoading.value = true
            _authMessage.value = null
            try {
                StreamEngineState.addLog("Starting Google & YouTube authorization...")
                when (val auth = GoogleYouTubeAuthHelper.requestYouTubeAuthorization(activity)) {
                    is YouTubeAuthOutcome.Authorized -> {
                        syncChannelAndStreamKey(auth.accessToken)
                    }
                    is YouTubeAuthOutcome.NeedsConsent -> {
                        _authLoading.value = false
                        onNeedsConsent(auth.pendingIntent)
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Google sign-in failed."
                _authMessage.value = msg
                _authLoading.value = false
                StreamEngineState.addLog("Google/YouTube connect failed: $msg")
            }
        }
    }

    fun fetchStreamKeyFromYouTube(
        activity: Activity,
        onNeedsConsent: (PendingIntent) -> Unit
    ) {
        if (_authLoading.value) return
        viewModelScope.launch {
            _authLoading.value = true
            _authMessage.value = null
            try {
                StreamEngineState.addLog("Syncing YouTube channel & auto-start Live broadcast...")
                when (val auth = GoogleYouTubeAuthHelper.requestYouTubeAuthorization(activity)) {
                    is YouTubeAuthOutcome.Authorized -> {
                        syncChannelAndStreamKey(auth.accessToken, forceFreshBroadcast = false)
                    }
                    is YouTubeAuthOutcome.NeedsConsent -> {
                        _authLoading.value = false
                        onNeedsConsent(auth.pendingIntent)
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to authorize YouTube access."
                _authMessage.value = msg
                _authLoading.value = false
                StreamEngineState.addLog("YouTube sync failed: $msg")
            }
        }
    }

    fun createFreshYouTubeBroadcast(
        activity: Activity,
        onNeedsConsent: (PendingIntent) -> Unit
    ) {
        if (_authLoading.value) return
        viewModelScope.launch {
            _authLoading.value = true
            _authMessage.value = null
            try {
                StreamEngineState.addLog("Creating a fresh auto-start YouTube Live broadcast...")
                when (val auth = GoogleYouTubeAuthHelper.requestYouTubeAuthorization(activity)) {
                    is YouTubeAuthOutcome.Authorized -> {
                        syncChannelAndStreamKey(auth.accessToken, forceFreshBroadcast = true)
                    }
                    is YouTubeAuthOutcome.NeedsConsent -> {
                        _authLoading.value = false
                        onNeedsConsent(auth.pendingIntent)
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to create fresh YouTube broadcast."
                _authMessage.value = msg
                _authLoading.value = false
                StreamEngineState.addLog("Fresh broadcast failed: $msg")
            }
        }
    }

    fun checkYouTubeBroadcastStatus(
        activity: Activity,
        onNeedsConsent: (PendingIntent) -> Unit
    ) {
        val broadcastId = youtubeBroadcastId.value
        if (broadcastId.isBlank() || _youtubeStatusChecking.value) return
        viewModelScope.launch {
            _youtubeStatusChecking.value = true
            try {
                when (val auth = GoogleYouTubeAuthHelper.requestYouTubeAuthorization(activity)) {
                    is YouTubeAuthOutcome.Authorized -> {
                        var status = YouTubeApiClient.fetchBroadcastStatus(auth.accessToken, broadcastId)
                        if (streamState.value == StreamState.LIVE &&
                            (status.lifeCycleStatus.equals("ready", true) || status.lifeCycleStatus.equals("testing", true))
                        ) {
                            try {
                                StreamEngineState.addLog("Broadcast stuck in '${status.lifeCycleStatus}' — forcing LIVE on YouTube...")
                                status = YouTubeApiClient.transitionBroadcastToLive(auth.accessToken, broadcastId)
                            } catch (te: Exception) {
                                StreamEngineState.addLog("Force-LIVE transition skipped: ${te.message}")
                            }
                        }
                        _youtubeLiveStatus.value = status.lifeCycleStatus
                        _youtubeConcurrentViewers.value = status.concurrentViewers
                        _authMessage.value = "YouTube status: ${status.lifeCycleStatus.uppercase()} (${status.privacyStatus}) • ${status.concurrentViewers} watching"
                        StreamEngineState.addLog("YouTube check: ${status.lifeCycleStatus} | viewers: ${status.concurrentViewers}")
                    }
                    is YouTubeAuthOutcome.NeedsConsent -> {
                        onNeedsConsent(auth.pendingIntent)
                    }
                }
            } catch (e: Exception) {
                StreamEngineState.addLog("Status check failed: ${e.message}")
            } finally {
                _youtubeStatusChecking.value = false
            }
        }
    }

    fun onYouTubeConsentResult(activity: Activity, data: Intent?) {
        viewModelScope.launch {
            _authLoading.value = true
            _authMessage.value = null
            try {
                val token = GoogleYouTubeAuthHelper.extractTokenFromConsentResult(activity, data)
                syncChannelAndStreamKey(token)
            } catch (e: Exception) {
                val msg = e.message ?: "YouTube permission was denied."
                _authMessage.value = msg
                _authLoading.value = false
                StreamEngineState.addLog("YouTube authorization failed: $msg")
            }
        }
    }

    fun onYouTubeConsentCancelled(activity: Activity, resultCode: Int, data: Intent?) {
        val detail = try {
            if (data != null) {
                Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
                "Sign-in cancelled (resultCode=$resultCode)."
            } else {
                "Sign-in cancelled (resultCode=$resultCode). Check Android OAuth Client (SHA-1 & package 'com.aistudio.loopstreampro.kzvqrm') and add your Gmail under Test Users in Google Cloud Console."
            }
        } catch (e: Exception) {
            GoogleYouTubeAuthHelper.formatGoogleError(e, activity)
        }
        _authMessage.value = detail
        _authLoading.value = false
        StreamEngineState.addLog("Google/YouTube consent cancelled: $detail")
    }

    private suspend fun syncChannelAndStreamKey(
        accessToken: String,
        forceFreshBroadcast: Boolean = false
    ) {
        try {
            val userInfo = try {
                YouTubeApiClient.fetchGoogleUserInfo(accessToken)
            } catch (_: Exception) {
                null
            }
            val email = userInfo?.email?.takeIf { it.isNotBlank() }
                ?: connectedEmail.value.ifBlank { "Google Account" }
            val displayName = userInfo?.name?.takeIf { it.isNotBlank() }
                ?: connectedDisplayName.value.ifBlank { email }

            val channel = YouTubeApiClient.fetchMyChannel(accessToken)
            prefs.saveConnectedAccount(
                email = email,
                displayName = displayName,
                channelId = channel.channelId,
                channelTitle = channel.title,
                channelHandle = channel.customUrl,
                subscriberCount = channel.subscriberCount
            )
            StreamEngineState.addLog("Connected $email -> YouTube: ${channel.title} (${channel.customUrl.ifBlank { channel.channelId }})")

            val title = _broadcastTitle.value.ifBlank { "LoopStream Pro 24/7 Live" }
            val privacy = _broadcastPrivacy.value.ifBlank { "public" }
            val broadcast = try {
                YouTubeApiClient.ensureAutoStartLiveBroadcast(
                    accessToken = accessToken,
                    title = title,
                    privacyStatus = privacy,
                    forceFreshBroadcast = forceFreshBroadcast
                )
            } catch (e: Exception) {
                StreamEngineState.addLog("Auto-start broadcast failed (${e.message}). Trying existing stream key...")
                null
            }

            if (broadcast != null) {
                prefs.saveBroadcastInfo(broadcast.broadcastId, broadcast.watchUrl)
                _serverUrl.value = broadcast.ingestionAddress
                _streamKey.value = broadcast.streamKey
                _youtubeLiveStatus.value = broadcast.lifeCycleStatus
                prefs.saveServerUrl(broadcast.ingestionAddress)
                prefs.saveStreamKey(broadcast.streamKey)
                _authMessage.value = "Live broadcast READY (${privacy.uppercase()}, auto-start)! Tap Start Live Stream — it will go LIVE on YouTube automatically."
                StreamEngineState.addLog("Auto-start YouTube Live bound: ${broadcast.title} (${broadcast.lifeCycleStatus})")
                StreamEngineState.addLog("Watch URL: ${broadcast.watchUrl}")
            } else {
                val liveStream = try {
                    YouTubeApiClient.fetchReusableLiveStream(accessToken)
                } catch (e: Exception) {
                    StreamEngineState.addLog("Note: could not auto-fetch stream key (${e.message}). Paste it manually if needed.")
                    null
                }
                if (liveStream != null) {
                    _serverUrl.value = liveStream.ingestionAddress
                    _streamKey.value = liveStream.streamKey
                    prefs.saveServerUrl(liveStream.ingestionAddress)
                    prefs.saveStreamKey(liveStream.streamKey)
                    _authMessage.value = "Stream Key synced (${liveStream.title}). Could not auto-create broadcast — enable Live in YouTube Studio or tap Sync / Create Live again."
                    StreamEngineState.addLog("Synced Stream Key from YouTube: ${liveStream.title} (${liveStream.streamStatus})")
                } else {
                    _authMessage.value = "Channel linked! Enable Live Streaming in YouTube Studio once, then tap Sync / Create Live."
                    StreamEngineState.addLog("No existing YouTube live stream found. Enable Live in YouTube Studio or paste your key manually.")
                }
            }
        } catch (e: Exception) {
            val msg = e.message ?: "Failed to load YouTube channel."
            _authMessage.value = msg
            StreamEngineState.addLog("YouTube channel sync error: $msg")
        } finally {
            _authLoading.value = false
        }
    }

    fun buildTelemetrySnapshot(): String {
        val playlistSummary = if (_playlistItems.value.isEmpty()) {
            "empty (0 videos)"
        } else {
            val h264Count = _playlistItems.value.count { it.meta.inspected && it.meta.isH264 }
            val unsupportedCount = _playlistItems.value.count { it.meta.inspected && !it.meta.isH264 }
            val aacCount = _playlistItems.value.count { it.meta.inspected && it.meta.hasAacAudio }
            val details = _playlistItems.value.take(6).joinToString("; ") { item ->
                "${item.name} [${item.meta.summaryText()}]"
            }
            "${_playlistItems.value.size} videos (H264=$h264Count, unsupported=$unsupportedCount, AAC=$aacCount) :: $details"
        }
        val recentLogs = logs.value.takeLast(35).joinToString("\n")
        return """
            streamState: ${streamState.value.name}
            currentBitrateKbps: ${currentBitrateKbps.value}
            streamResolution: ${streamResolution.value.ifBlank { "unknown" }}
            streamFps: ${streamFps.value}
            videoFramesSent: ${videoFramesSent.value}
            audioFramesSent: ${audioFramesSent.value}
            reconnectCount: ${reconnectCount.value}
            loopCount: ${loopCount.value}
            elapsedSeconds: ${elapsedSeconds.value}
            currentVideo: ${currentVideoName.value.ifBlank { "none" }}
            batteryTempC: ${batteryTemp.value}
            batteryPct: ${batteryPct.value}
            qualityPreset: ${quality.value}
            serverUrl: ${_serverUrl.value}
            hasStreamKey: ${_streamKey.value.isNotBlank()}
            googleAccountConnected: ${connectedEmail.value.isNotBlank()}
            youtubeLiveStatus: ${youtubeLiveStatus.value.ifBlank { "unknown" }}
            youtubeConcurrentViewers: ${youtubeConcurrentViewers.value}
            youtubeWatchUrl: ${youtubeWatchUrl.value.ifBlank { "none" }}
            broadcastPrivacy: ${_broadcastPrivacy.value}
            playlist: $playlistSummary
            recentLogs:
            ${recentLogs.ifBlank { "(no logs yet)" }}
        """.trimIndent()
    }

    fun runAiDiagnosis(applyAutoFix: Boolean = aiAutoHealEnabled.value) {
        if (_aiDiagnosisState.value is AiDiagnosisUiState.Loading) return
        viewModelScope.launch {
            _aiDiagnosisState.value = AiDiagnosisUiState.Loading
            try {
                if (!ensureFirebaseInitialized(getApplication())) {
                    _aiDiagnosisState.value = AiDiagnosisUiState.Error(
                        "Firebase could not initialize. Rebuild APK with google-services.json or contact support."
                    )
                    return@launch
                }
                val snapshot = buildTelemetrySnapshot()
                val diagnosis = StreamGuardianAi.diagnoseStream(snapshot)
                _aiDiagnosisState.value = AiDiagnosisUiState.Success(diagnosis)
                StreamEngineState.addLog("AI Diagnosis [${diagnosis.severity}]: ${diagnosis.summary}")
                if (applyAutoFix && diagnosis.autoAction != GuardianAutoAction.NONE) {
                    applyGuardianAction(diagnosis.autoAction)
                }
            } catch (e: TimeoutCancellationException) {
                val msg = "AI scan timed out. Internet connection check karke dobara try karo."
                Log.e(VM_TAG, "AI diagnosis timed out", e)
                _aiDiagnosisState.value = AiDiagnosisUiState.Error(msg)
                StreamEngineState.addLog("AI Guardian timeout: ${e.message}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val rawMsg = e.message ?: "AI diagnosis failed."
                val msg = if (rawMsg.contains("App Check", ignoreCase = true) || rawMsg.contains("unexpected", ignoreCase = true)) {
                    "$rawMsg\n(Tip: Install latest APK with reCAPTCHA App Check & ensure Google Play Services is updated.)"
                } else {
                    rawMsg
                }
                Log.e(VM_TAG, "AI diagnosis error", e)
                _aiDiagnosisState.value = AiDiagnosisUiState.Error(msg)
                StreamEngineState.addLog("AI Guardian error: $rawMsg")
            }
        }
    }

    fun applyGuardianAction(action: GuardianAutoAction) {
        val context = getApplication<Application>()
        when (action) {
            GuardianAutoAction.NONE -> Unit
            GuardianAutoAction.TEST_RTMPS -> {
                _lastAutoFixApplied.value = "Ran RTMPS connection test"
                StreamEngineState.addLog("AI Auto-Fix: Testing RTMPS endpoint...")
                testConnection()
            }
            GuardianAutoAction.LOWER_QUALITY_DATA_SAVER -> {
                val preset = "480p Quiz / Data Saver (700 kbps, 24 fps)"
                updateQuality(preset)
                _lastAutoFixApplied.value = "Switched preset to 480p Data Saver"
                StreamEngineState.addLog("AI Auto-Fix: Lowered preset to 480p Data Saver (700 kbps, 24 fps).")
            }
            GuardianAutoAction.SKIP_VIDEO -> {
                _lastAutoFixApplied.value = "Skipped to next video"
                StreamEngineState.addLog("AI Auto-Fix: Skipping current video...")
                skipNextVideo()
            }
            GuardianAutoAction.RESTART_STREAM -> {
                val now = System.currentTimeMillis()
                if (now - lastAutoRestartMs < AUTO_RESTART_COOLDOWN_MS) {
                    StreamEngineState.addLog("AI Auto-Fix: Restart skipped (30s cooldown active).")
                    return
                }
                if (_playlistItems.value.isEmpty() || _streamKey.value.isBlank()) {
                    _lastAutoFixApplied.value = "Cannot restart: add video & stream key first"
                    StreamEngineState.addLog("AI Auto-Fix: Restart skipped (playlist or stream key missing).")
                    return
                }
                lastAutoRestartMs = now
                _lastAutoFixApplied.value = "Restarted live stream"
                StreamEngineState.addLog("AI Auto-Fix: Restarting live stream...")
                startStream()
            }
            GuardianAutoAction.REFRESH_BROADCAST -> {
                viewModelScope.launch {
                    try {
                        val silentToken = GoogleYouTubeAuthHelper.tryGetSilentAccessToken(context)
                        if (silentToken == null) {
                            _lastAutoFixApplied.value = "Tap Sync / Fresh Live in Studio (sign-in needed)"
                            StreamEngineState.addLog("AI Auto-Fix: Silent Google token unavailable. Tap Sync / Create Live in Studio.")
                            return@launch
                        }
                        val title = _broadcastTitle.value.ifBlank { "LoopStream Pro 24/7 Live" }
                        val privacy = _broadcastPrivacy.value.ifBlank { "public" }
                        val broadcast = YouTubeApiClient.ensureAutoStartLiveBroadcast(
                            accessToken = silentToken,
                            title = title,
                            privacyStatus = privacy,
                            forceFreshBroadcast = true
                        )
                        prefs.saveBroadcastInfo(broadcast.broadcastId, broadcast.watchUrl)
                        _serverUrl.value = broadcast.ingestionAddress
                        _streamKey.value = broadcast.streamKey
                        _youtubeLiveStatus.value = broadcast.lifeCycleStatus
                        prefs.saveServerUrl(broadcast.ingestionAddress)
                        prefs.saveStreamKey(broadcast.streamKey)
                        _lastAutoFixApplied.value = "Created fresh auto-start YouTube broadcast"
                        StreamEngineState.addLog("AI Auto-Fix: Fresh YouTube broadcast created (${broadcast.watchUrl})")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(VM_TAG, "AI Refresh Broadcast failed", e)
                        _lastAutoFixApplied.value = "Fresh broadcast failed: ${e.message}"
                        StreamEngineState.addLog("AI Auto-Fix failed (REFRESH_BROADCAST): ${e.message}")
                    }
                }
            }
            GuardianAutoAction.CLEAR_LOGS -> {
                _lastAutoFixApplied.value = "Cleared noisy console logs"
                clearLogs()
            }
        }
    }

    fun askAiGuardian(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        if (_aiChatState.value is AiChatUiState.Loading || _aiChatState.value is AiChatUiState.Streaming) return

        val historySnapshot = _aiChatMessages.value
        _aiChatMessages.value = historySnapshot + GuardianChatMessage(isUser = true, text = trimmed)
        _aiChatState.value = AiChatUiState.Loading

        viewModelScope.launch {
            try {
                if (!ensureFirebaseInitialized(getApplication())) {
                    _aiChatState.value = AiChatUiState.Error(
                        "Firebase could not initialize. Please try again after updating the app."
                    )
                    return@launch
                }
                val reply = StreamGuardianAi.askGuardianStream(
                    question = trimmed,
                    telemetrySnapshot = buildTelemetrySnapshot(),
                    history = historySnapshot,
                    onPartial = { partial ->
                        _aiChatState.value = AiChatUiState.Streaming(partial)
                    }
                )
                if (reply.isBlank()) {
                    _aiChatState.value = AiChatUiState.Error("AI returned an empty response. Please try again.")
                } else {
                    _aiChatMessages.value = _aiChatMessages.value + GuardianChatMessage(isUser = false, text = reply)
                    _aiChatState.value = AiChatUiState.Idle
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(VM_TAG, "AI chat timed out", e)
                _aiChatState.value = AiChatUiState.Error("Response timed out. Dobara try karo.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val rawMsg = e.message ?: "Could not reach AI Stream Guardian."
                val msg = if (rawMsg.contains("App Check", ignoreCase = true) || rawMsg.contains("unexpected", ignoreCase = true)) {
                    "$rawMsg\n(Tip: Rebuild/install latest APK so reCAPTCHA App Check activates.)"
                } else {
                    rawMsg
                }
                Log.e(VM_TAG, "AI chat failed", e)
                _aiChatState.value = AiChatUiState.Error(msg)
            }
        }
    }

    fun clearAiChat() {
        _aiChatMessages.value = emptyList()
        _aiChatState.value = AiChatUiState.Idle
    }

    fun disconnectGoogleAccount() {
        viewModelScope.launch {
            GoogleYouTubeAuthHelper.clearSession(getApplication())
            prefs.clearConnectedAccount()
            _youtubeLiveStatus.value = ""
            _youtubeConcurrentViewers.value = "0"
            _authMessage.value = null
            StreamEngineState.addLog("Disconnected Google/YouTube account.")
        }
    }
}
