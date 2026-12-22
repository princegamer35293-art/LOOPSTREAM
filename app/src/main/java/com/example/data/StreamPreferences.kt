package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "stream_pro_preferences")

class StreamPreferences(private val context: Context) {

    companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val STREAM_KEY = stringPreferencesKey("stream_key")
        val QUALITY = stringPreferencesKey("quality")
        val INFINITE_LOOP = booleanPreferencesKey("infinite_loop")
        val SHUFFLE = booleanPreferencesKey("shuffle")
        val AUTO_RESTART_8H = booleanPreferencesKey("auto_restart_8h")
        val DATA_CAP_ENABLED = booleanPreferencesKey("data_cap_enabled")
        val DATA_CAP_LIMIT_GB = floatPreferencesKey("data_cap_limit_gb")
        val DAILY_DATA_USED_BYTES = longPreferencesKey("daily_data_used_bytes")
        val MONTHLY_DATA_USED_BYTES = longPreferencesKey("monthly_data_used_bytes")
        val QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START_HOUR = intPreferencesKey("quiet_start_hour")
        val QUIET_START_MINUTE = intPreferencesKey("quiet_start_minute")
        val QUIET_END_HOUR = intPreferencesKey("quiet_end_hour")
        val QUIET_END_MINUTE = intPreferencesKey("quiet_end_minute")
        val PLAYLIST_URIS = stringPreferencesKey("playlist_uris")
        val PLAYLIST_NAMES = stringPreferencesKey("playlist_names")
        val CONNECTED_EMAIL = stringPreferencesKey("connected_email")
        val CONNECTED_DISPLAY_NAME = stringPreferencesKey("connected_display_name")
        val YOUTUBE_CHANNEL_ID = stringPreferencesKey("youtube_channel_id")
        val YOUTUBE_CHANNEL_TITLE = stringPreferencesKey("youtube_channel_title")
        val YOUTUBE_CHANNEL_HANDLE = stringPreferencesKey("youtube_channel_handle")
        val YOUTUBE_SUBSCRIBER_COUNT = stringPreferencesKey("youtube_subscriber_count")
        val YOUTUBE_BROADCAST_ID = stringPreferencesKey("youtube_broadcast_id")
        val YOUTUBE_WATCH_URL = stringPreferencesKey("youtube_watch_url")
        val BROADCAST_TITLE = stringPreferencesKey("broadcast_title")
        val BROADCAST_PRIVACY = stringPreferencesKey("broadcast_privacy")
        val THERMAL_GUARD_ENABLED = booleanPreferencesKey("thermal_guard_enabled")
        val PLAYLIST_META = stringPreferencesKey("playlist_meta")
        val WAS_STREAMING = booleanPreferencesKey("was_streaming")
        val AI_AUTO_HEAL = booleanPreferencesKey("ai_auto_heal")
        val LAST_STOP_REASON = stringPreferencesKey("last_stop_reason")
    }

    val serverUrlFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[SERVER_URL] ?: "rtmps://a.rtmps.youtube.com/live2" }
    val streamKeyFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[STREAM_KEY] ?: "" }
    val qualityFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[QUALITY] ?: "480p Quiz / Data Saver (700 kbps, 24 fps)" }
    val infiniteLoopFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[INFINITE_LOOP] ?: true }
    val shuffleFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[SHUFFLE] ?: false }
    val autoRestart8hFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[AUTO_RESTART_8H] ?: true }
    val dataCapEnabledFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[DATA_CAP_ENABLED] ?: true }
    val dataCapLimitGbFlow: Flow<Float> = context.dataStore.data.map { prefs -> prefs[DATA_CAP_LIMIT_GB] ?: 270.0f }
    val dailyDataUsedBytesFlow: Flow<Long> = context.dataStore.data.map { prefs -> prefs[DAILY_DATA_USED_BYTES] ?: 0L }
    val monthlyDataUsedBytesFlow: Flow<Long> = context.dataStore.data.map { prefs -> prefs[MONTHLY_DATA_USED_BYTES] ?: 0L }
    val quietHoursEnabledFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[QUIET_HOURS_ENABLED] ?: false }
    val quietStartHourFlow: Flow<Int> = context.dataStore.data.map { prefs -> prefs[QUIET_START_HOUR] ?: 1 }
    val quietStartMinuteFlow: Flow<Int> = context.dataStore.data.map { prefs -> prefs[QUIET_START_MINUTE] ?: 0 }
    val quietEndHourFlow: Flow<Int> = context.dataStore.data.map { prefs -> prefs[QUIET_END_HOUR] ?: 7 }
    val quietEndMinuteFlow: Flow<Int> = context.dataStore.data.map { prefs -> prefs[QUIET_END_MINUTE] ?: 0 }
    val playlistUrisFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        val raw = prefs[PLAYLIST_URIS] ?: ""
        if (raw.isBlank()) emptyList() else raw.split("|||")
    }
    val playlistNamesFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        val raw = prefs[PLAYLIST_NAMES] ?: ""
        if (raw.isBlank()) emptyList() else raw.split("|||")
    }
    val connectedEmailFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[CONNECTED_EMAIL] ?: "" }
    val connectedDisplayNameFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[CONNECTED_DISPLAY_NAME] ?: "" }
    val youtubeChannelIdFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[YOUTUBE_CHANNEL_ID] ?: "" }
    val youtubeChannelTitleFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[YOUTUBE_CHANNEL_TITLE] ?: "" }
    val youtubeChannelHandleFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[YOUTUBE_CHANNEL_HANDLE] ?: "" }
    val youtubeSubscriberCountFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[YOUTUBE_SUBSCRIBER_COUNT] ?: "" }
    val youtubeBroadcastIdFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[YOUTUBE_BROADCAST_ID] ?: "" }
    val youtubeWatchUrlFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[YOUTUBE_WATCH_URL] ?: "" }
    val broadcastTitleFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[BROADCAST_TITLE] ?: "LoopStream Pro 24/7 Live" }
    val broadcastPrivacyFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[BROADCAST_PRIVACY] ?: "public" }
    val thermalGuardEnabledFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[THERMAL_GUARD_ENABLED] ?: true }
    val wasStreamingFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[WAS_STREAMING] ?: false }
    val aiAutoHealFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[AI_AUTO_HEAL] ?: true }
    val lastStopReasonFlow: Flow<String> = context.dataStore.data.map { prefs -> prefs[LAST_STOP_REASON] ?: "" }
    val playlistMetaFlow: Flow<List<String>> = context.dataStore.data.map { prefs ->
        val raw = prefs[PLAYLIST_META] ?: ""
        if (raw.isBlank()) emptyList() else raw.split("|||")
    }

    suspend fun saveServerUrl(url: String) { context.dataStore.edit { it[SERVER_URL] = url } }
    suspend fun saveStreamKey(key: String) { context.dataStore.edit { it[STREAM_KEY] = key } }
    suspend fun saveQuality(quality: String) { context.dataStore.edit { it[QUALITY] = quality } }
    suspend fun saveInfiniteLoop(enabled: Boolean) { context.dataStore.edit { it[INFINITE_LOOP] = enabled } }
    suspend fun saveShuffle(enabled: Boolean) { context.dataStore.edit { it[SHUFFLE] = enabled } }
    suspend fun saveAutoRestart8h(enabled: Boolean) { context.dataStore.edit { it[AUTO_RESTART_8H] = enabled } }
    suspend fun saveDataCapEnabled(enabled: Boolean) { context.dataStore.edit { it[DATA_CAP_ENABLED] = enabled } }
    suspend fun saveDataCapLimitGb(limit: Float) { context.dataStore.edit { it[DATA_CAP_LIMIT_GB] = limit } }
    
    suspend fun addDataUsed(bytes: Long) {
        context.dataStore.edit { prefs ->
            val dailyCurrent = prefs[DAILY_DATA_USED_BYTES] ?: 0L
            val monthlyCurrent = prefs[MONTHLY_DATA_USED_BYTES] ?: 0L
            prefs[DAILY_DATA_USED_BYTES] = dailyCurrent + bytes
            prefs[MONTHLY_DATA_USED_BYTES] = monthlyCurrent + bytes
        }
    }

    suspend fun resetDailyData() { context.dataStore.edit { it[DAILY_DATA_USED_BYTES] = 0L } }
    suspend fun resetMonthlyData() { context.dataStore.edit { it[MONTHLY_DATA_USED_BYTES] = 0L } }

    suspend fun saveQuietHours(enabled: Boolean, startH: Int, startM: Int, endH: Int, endM: Int) {
        context.dataStore.edit { prefs ->
            prefs[QUIET_HOURS_ENABLED] = enabled
            prefs[QUIET_START_HOUR] = startH
            prefs[QUIET_START_MINUTE] = startM
            prefs[QUIET_END_HOUR] = endH
            prefs[QUIET_END_MINUTE] = endM
        }
    }

    suspend fun saveBroadcastSettings(title: String, privacy: String) {
        context.dataStore.edit { prefs ->
            prefs[BROADCAST_TITLE] = title
            prefs[BROADCAST_PRIVACY] = privacy
        }
    }

    suspend fun saveThermalGuardEnabled(enabled: Boolean) {
        context.dataStore.edit { it[THERMAL_GUARD_ENABLED] = enabled }
    }

    suspend fun saveWasStreaming(active: Boolean) {
        context.dataStore.edit { it[WAS_STREAMING] = active }
    }

    suspend fun saveAiAutoHealEnabled(enabled: Boolean) {
        context.dataStore.edit { it[AI_AUTO_HEAL] = enabled }
    }

    suspend fun saveLastStopReason(reason: String) {
        context.dataStore.edit { it[LAST_STOP_REASON] = reason }
    }

    suspend fun savePlaylist(uris: List<String>, names: List<String>, metas: List<String> = emptyList()) {
        context.dataStore.edit { prefs ->
            prefs[PLAYLIST_URIS] = uris.joinToString("|||")
            prefs[PLAYLIST_NAMES] = names.joinToString("|||")
            prefs[PLAYLIST_META] = metas.joinToString("|||")
        }
    }

    suspend fun saveConnectedAccount(
        email: String,
        displayName: String,
        channelId: String,
        channelTitle: String,
        channelHandle: String,
        subscriberCount: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[CONNECTED_EMAIL] = email
            prefs[CONNECTED_DISPLAY_NAME] = displayName
            prefs[YOUTUBE_CHANNEL_ID] = channelId
            prefs[YOUTUBE_CHANNEL_TITLE] = channelTitle
            prefs[YOUTUBE_CHANNEL_HANDLE] = channelHandle
            prefs[YOUTUBE_SUBSCRIBER_COUNT] = subscriberCount
        }
    }

    suspend fun saveBroadcastInfo(broadcastId: String, watchUrl: String) {
        context.dataStore.edit { prefs ->
            prefs[YOUTUBE_BROADCAST_ID] = broadcastId
            prefs[YOUTUBE_WATCH_URL] = watchUrl
        }
    }

    suspend fun clearConnectedAccount() {
        context.dataStore.edit { prefs ->
            prefs.remove(CONNECTED_EMAIL)
            prefs.remove(CONNECTED_DISPLAY_NAME)
            prefs.remove(YOUTUBE_CHANNEL_ID)
            prefs.remove(YOUTUBE_CHANNEL_TITLE)
            prefs.remove(YOUTUBE_CHANNEL_HANDLE)
            prefs.remove(YOUTUBE_SUBSCRIBER_COUNT)
            prefs.remove(YOUTUBE_BROADCAST_ID)
            prefs.remove(YOUTUBE_WATCH_URL)
        }
    }
}
