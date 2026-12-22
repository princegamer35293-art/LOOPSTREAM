package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.StreamPreferences
import com.example.service.StreamEngineState
import com.example.service.StreamState
import com.example.service.StreamingForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlaylistItem(val uri: String, val name: String)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = StreamPreferences(application)

    val serverUrl: StateFlow<String> = prefs.serverUrlFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "rtmps://a.rtmps.youtube.com/live2")
    val streamKey: StateFlow<String> = prefs.streamKeyFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val quality: StateFlow<String> = prefs.qualityFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "480p Quiz / Data Saver (700 kbps, 24 fps)")
    val infiniteLoop: StateFlow<Boolean> = prefs.infiniteLoopFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val shuffle: StateFlow<Boolean> = prefs.shuffleFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val autoRestart8h: StateFlow<Boolean> = prefs.autoRestart8hFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val dataCapEnabled: StateFlow<Boolean> = prefs.dataCapEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val dataCapLimitGb: StateFlow<Float> = prefs.dataCapLimitGbFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 270.0f)
    val dailyDataUsedBytes: StateFlow<Long> = prefs.dailyDataUsedBytesFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val monthlyDataUsedBytes: StateFlow<Long> = prefs.monthlyDataUsedBytesFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val quietHoursEnabled: StateFlow<Boolean> = prefs.quietHoursEnabledFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val quietStartHour: StateFlow<Int> = prefs.quietStartHourFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1)
    val quietStartMinute: StateFlow<Int> = prefs.quietStartMinuteFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val quietEndHour: StateFlow<Int> = prefs.quietEndHourFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 7)
    val quietEndMinute: StateFlow<Int> = prefs.quietEndMinuteFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _playlistItems = MutableStateFlow<List<PlaylistItem>>(emptyList())
    val playlistItems: StateFlow<List<PlaylistItem>> = _playlistItems.asStateFlow()

    val streamState: StateFlow<StreamState> = StreamEngineState.state
    val loopCount: StateFlow<Int> = StreamEngineState.loopCount
    val elapsedSeconds: StateFlow<Long> = StreamEngineState.elapsedSeconds
    val restartCountdown: StateFlow<Long> = StreamEngineState.restartCountdown
    val currentVideoName: StateFlow<String> = StreamEngineState.currentVideoName
    val reconnectCount: StateFlow<Int> = StreamEngineState.reconnectCount
    val sessionBytes: StateFlow<Long> = StreamEngineState.sessionBytes
    val batteryTemp: StateFlow<Float> = StreamEngineState.batteryTemp
    val batteryPct: StateFlow<Int> = StreamEngineState.batteryPct
    val logs: StateFlow<List<String>> = StreamEngineState.logs

    init {
        viewModelScope.launch {
            val uris = prefs.playlistUrisFlow.first()
            val names = prefs.playlistNamesFlow.first()
            val items = mutableListOf<PlaylistItem>()
            for (i in uris.indices) {
                if (i < names.size) {
                    items.add(PlaylistItem(uris[i], names[i]))
                }
            }
            _playlistItems.value = items
        }
    }

    fun updateServerUrl(url: String) { viewModelScope.launch { prefs.saveServerUrl(url) } }
    fun updateStreamKey(key: String) { viewModelScope.launch { prefs.saveStreamKey(key) } }
    fun updateQuality(q: String) { viewModelScope.launch { prefs.saveQuality(q) } }
    fun updateInfiniteLoop(enabled: Boolean) { viewModelScope.launch { prefs.saveInfiniteLoop(enabled) } }
    fun updateShuffle(enabled: Boolean) { viewModelScope.launch { prefs.saveShuffle(enabled) } }
    fun updateAutoRestart8h(enabled: Boolean) { viewModelScope.launch { prefs.saveAutoRestart8h(enabled) } }
    fun updateDataCapEnabled(enabled: Boolean) { viewModelScope.launch { prefs.saveDataCapEnabled(enabled) } }
    fun updateDataCapLimitGb(limit: Float) { viewModelScope.launch { prefs.saveDataCapLimitGb(limit) } }
    
    fun resetCounters() {
        viewModelScope.launch {
            prefs.resetDailyData()
            prefs.resetMonthlyData()
            StreamEngineState.addLog("Data usage counters reset to zero.")
        }
    }

    fun updateQuietHours(enabled: Boolean, startH: Int, startM: Int, endH: Int, endM: Int) {
        viewModelScope.launch { prefs.saveQuietHours(enabled, startH, startM, endH, endM) }
    }

    fun addVideos(newUris: List<Uri>) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val currentList = _playlistItems.value.toMutableList()
            for (uri in newUris) {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e: Exception) {
                    // Ignore
                }
                var name = uri.lastPathSegment ?: "Video"
                try {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (cursor.moveToFirst() && nameIndex != -1) {
                            name = cursor.getString(nameIndex)
                        }
                    }
                } catch (e: Exception) {
                    // Ignore
                }
                currentList.add(PlaylistItem(uri.toString(), name))
            }
            _playlistItems.value = currentList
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

    private suspend fun saveCurrentPlaylist() {
        val uris = _playlistItems.value.map { it.uri }
        val names = _playlistItems.value.map { it.name }
        prefs.savePlaylist(uris, names)
    }

    fun testConnection() {
        viewModelScope.launch {
            val endpoint = com.example.service.RtmpPublisher.parseEndpoint(serverUrl.value, streamKey.value)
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
            if (result == null) {
                StreamEngineState.addLog("Connection test SUCCESS: ${endpoint.host}:${endpoint.port} is reachable.")
            } else {
                StreamEngineState.addLog("Connection test FAILED: $result")
            }
        }
    }

    fun startStream() {
        val context = getApplication<Application>()
        val uris = _playlistItems.value.map { it.uri }
        val names = _playlistItems.value.map { it.name }

        if (uris.isEmpty()) {
            StreamEngineState.addLog("Cannot start stream: Playlist is empty.")
            return
        }
        if (streamKey.value.isBlank()) {
            StreamEngineState.addLog("Cannot start stream: Enter your YouTube Stream Key first.")
            return
        }

        val intent = Intent(context, StreamingForegroundService::class.java).apply {
            action = StreamingForegroundService.ACTION_START
            putExtra(StreamingForegroundService.EXTRA_URL, serverUrl.value)
            putExtra(StreamingForegroundService.EXTRA_KEY, streamKey.value)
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
}
