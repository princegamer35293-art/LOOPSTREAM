package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class GoogleUserInfo(
    val email: String,
    val name: String
)

data class YouTubeChannelInfo(
    val channelId: String,
    val title: String,
    val customUrl: String,
    val subscriberCount: String
)

data class YouTubeLiveStreamInfo(
    val streamId: String,
    val title: String,
    val ingestionAddress: String,
    val streamKey: String,
    val streamStatus: String
)

data class YouTubeBroadcastInfo(
    val broadcastId: String,
    val title: String,
    val watchUrl: String,
    val lifeCycleStatus: String,
    val ingestionAddress: String,
    val streamKey: String
)

data class YouTubeBroadcastStatus(
    val broadcastId: String,
    val lifeCycleStatus: String,
    val privacyStatus: String,
    val concurrentViewers: String
)

object YouTubeApiClient {

    suspend fun fetchGoogleUserInfo(accessToken: String): GoogleUserInfo = withContext(Dispatchers.IO) {
        val url = URL("https://www.googleapis.com/oauth2/v3/userinfo")
        val json = performRequest("GET", url, accessToken, null)
        GoogleUserInfo(
            email = json.optString("email", ""),
            name = json.optString("name", json.optString("email", "Google User"))
        )
    }

    suspend fun fetchMyChannel(accessToken: String): YouTubeChannelInfo = withContext(Dispatchers.IO) {
        val url = URL("https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true")
        val json = performRequest("GET", url, accessToken, null)
        val items = json.optJSONArray("items")
            ?: throw IOException("No YouTube channel found on this Google account.")
        if (items.length() == 0) {
            throw IOException("No YouTube channel found on this Google account. Create a channel on YouTube first.")
        }

        val item = items.getJSONObject(0)
        val snippet = item.optJSONObject("snippet")
        val stats = item.optJSONObject("statistics")
        val subs = if (stats?.optBoolean("hiddenSubscriberCount", false) == true) {
            "Hidden"
        } else {
            stats?.optString("subscriberCount", "0") ?: "0"
        }

        YouTubeChannelInfo(
            channelId = item.optString("id", ""),
            title = snippet?.optString("title", "YouTube Channel") ?: "YouTube Channel",
            customUrl = snippet?.optString("customUrl", "") ?: "",
            subscriberCount = subs
        )
    }

    suspend fun fetchReusableLiveStream(accessToken: String): YouTubeLiveStreamInfo? = withContext(Dispatchers.IO) {
        val url = URL("https://www.googleapis.com/youtube/v3/liveStreams?part=snippet,cdn,status&mine=true&maxResults=10")
        val json = performRequest("GET", url, accessToken, null)
        val items = json.optJSONArray("items") ?: return@withContext null
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val cdn = item.optJSONObject("cdn") ?: continue
            val ingestion = cdn.optJSONObject("ingestionInfo") ?: continue
            val streamKey = ingestion.optString("streamName", "")
            val rtmpsAddr = ingestion.optString("rtmpsIngestionAddress", "")
                .ifBlank { ingestion.optString("ingestionAddress", "") }
            if (streamKey.isNotBlank() && rtmpsAddr.isNotBlank()) {
                val snippet = item.optJSONObject("snippet")
                val status = item.optJSONObject("status")
                return@withContext YouTubeLiveStreamInfo(
                    streamId = item.optString("id", ""),
                    title = snippet?.optString("title", "Default stream") ?: "Default stream",
                    ingestionAddress = rtmpsAddr,
                    streamKey = streamKey,
                    streamStatus = status?.optString("streamStatus", "ready") ?: "ready"
                )
            }
        }
        null
    }

    suspend fun fetchBroadcastStatus(
        accessToken: String,
        broadcastId: String
    ): YouTubeBroadcastStatus = withContext(Dispatchers.IO) {
        val encId = URLEncoder.encode(broadcastId, "UTF-8")
        val url = URL("https://www.googleapis.com/youtube/v3/liveBroadcasts?part=status,snippet&id=$encId")
        val json = performRequest("GET", url, accessToken, null)
        val items = json.optJSONArray("items")
            ?: throw IOException("Broadcast not found on YouTube.")
        if (items.length() == 0) {
            throw IOException("Broadcast not found on YouTube.")
        }
        val item = items.getJSONObject(0)
        val status = item.optJSONObject("status")
        val lifeCycle = status?.optString("lifeCycleStatus", "unknown") ?: "unknown"
        val privacy = status?.optString("privacyStatus", "unknown") ?: "unknown"

        // Fetch concurrent viewers from videos endpoint
        val viewers = try {
            val vUrl = URL("https://www.googleapis.com/youtube/v3/videos?part=liveStreamingDetails&id=$encId")
            val vJson = performRequest("GET", vUrl, accessToken, null)
            val vItems = vJson.optJSONArray("items")
            if (vItems != null && vItems.length() > 0) {
                vItems.getJSONObject(0)
                    .optJSONObject("liveStreamingDetails")
                    ?.optString("concurrentViewers", "0")
                    ?.ifBlank { "0" } ?: "0"
            } else "0"
        } catch (_: Exception) {
            "0"
        }

        YouTubeBroadcastStatus(
            broadcastId = broadcastId,
            lifeCycleStatus = lifeCycle,
            privacyStatus = privacy,
            concurrentViewers = viewers
        )
    }

    suspend fun transitionBroadcastToLive(
        accessToken: String,
        broadcastId: String
    ): YouTubeBroadcastStatus = withContext(Dispatchers.IO) {
        val encId = URLEncoder.encode(broadcastId, "UTF-8")
        val url = URL("https://www.googleapis.com/youtube/v3/liveBroadcasts/transition?broadcastStatus=live&id=$encId&part=status,snippet")
        val json = performRequest("POST", url, accessToken, null)
        val status = json.optJSONObject("status")
        YouTubeBroadcastStatus(
            broadcastId = broadcastId,
            lifeCycleStatus = status?.optString("lifeCycleStatus", "live") ?: "live",
            privacyStatus = status?.optString("privacyStatus", "public") ?: "public",
            concurrentViewers = "0"
        )
    }

    /**
     * Ensures the connected channel has both a reusable RTMPS liveStream and an
     * auto-start public liveBroadcast bound together so streaming immediately goes
     * visible on YouTube without clicking Go Live manually.
     */
    suspend fun ensureAutoStartLiveBroadcast(
        accessToken: String,
        title: String = "LoopStream Pro 24/7 Live",
        privacyStatus: String = "public",
        forceFreshBroadcast: Boolean = false
    ): YouTubeBroadcastInfo = withContext(Dispatchers.IO) {
        // 1. Get existing stream or create a new reusable one
        val stream = fetchReusableLiveStream(accessToken) ?: createReusableLiveStream(accessToken, title)

        // 2. Check for a healthy existing active/live or auto-start upcoming broadcast
        val existing = if (forceFreshBroadcast) null else findOpenBroadcast(accessToken)
        val broadcastId: String
        val finalTitle: String
        val lifeCycle: String
        val alreadyBoundStreamId: String

        if (existing != null) {
            broadcastId = existing.id
            finalTitle = existing.title
            lifeCycle = existing.lifeCycleStatus
            alreadyBoundStreamId = existing.boundStreamId
        } else {
            val created = createLiveBroadcast(accessToken, title, privacyStatus)
            broadcastId = created.id
            finalTitle = created.title
            lifeCycle = created.lifeCycleStatus
            alreadyBoundStreamId = ""
        }

        // 3. Bind broadcast to stream so RTMPS ingest feeds the visible YouTube broadcast
        if (alreadyBoundStreamId != stream.streamId) {
            val encBroadcastId = URLEncoder.encode(broadcastId, "UTF-8")
            val encStreamId = URLEncoder.encode(stream.streamId, "UTF-8")
            val bindUrl = URL("https://www.googleapis.com/youtube/v3/liveBroadcasts/bind?id=$encBroadcastId&part=id,contentDetails&streamId=$encStreamId")
            try {
                performRequest("POST", bindUrl, accessToken, null)
            } catch (e: Exception) {
                if (existing == null || lifeCycle != "live") {
                    throw e
                }
            }
        }

        YouTubeBroadcastInfo(
            broadcastId = broadcastId,
            title = finalTitle,
            watchUrl = "https://youtube.com/watch?v=$broadcastId",
            lifeCycleStatus = lifeCycle,
            ingestionAddress = stream.ingestionAddress,
            streamKey = stream.streamKey
        )
    }

    private data class OpenBroadcast(
        val id: String,
        val title: String,
        val lifeCycleStatus: String,
        val boundStreamId: String
    )

    private fun createReusableLiveStream(accessToken: String, title: String): YouTubeLiveStreamInfo {
        val url = URL("https://www.googleapis.com/youtube/v3/liveStreams?part=snippet,cdn,contentDetails")
        val body = JSONObject().apply {
            put("snippet", JSONObject().apply {
                put("title", title)
            })
            put("cdn", JSONObject().apply {
                put("ingestionType", "rtmp")
                put("resolution", "variable")
                put("frameRate", "variable")
            })
            put("contentDetails", JSONObject().apply {
                put("isReusable", true)
            })
        }
        val item = performRequest("POST", url, accessToken, body)
        val ingestion = item.optJSONObject("cdn")?.optJSONObject("ingestionInfo")
            ?: throw IOException("YouTube did not return ingestion info for the new live stream.")
        val key = ingestion.optString("streamName", "")
        val addr = ingestion.optString("rtmpsIngestionAddress", "")
            .ifBlank { ingestion.optString("ingestionAddress", "") }
        return YouTubeLiveStreamInfo(
            streamId = item.optString("id", ""),
            title = title,
            ingestionAddress = addr,
            streamKey = key,
            streamStatus = "ready"
        )
    }

    private fun findOpenBroadcast(accessToken: String): OpenBroadcast? {
        for (status in listOf("active", "upcoming")) {
            val url = URL("https://www.googleapis.com/youtube/v3/liveBroadcasts?part=snippet,status,contentDetails&broadcastStatus=$status&maxResults=10")
            val json = try {
                performRequest("GET", url, accessToken, null)
            } catch (_: Exception) {
                continue
            }
            val items = json.optJSONArray("items") ?: continue
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val id = item.optString("id", "")
                val title = item.optJSONObject("snippet")?.optString("title", "Live Broadcast") ?: "Live Broadcast"
                val lifeCycle = item.optJSONObject("status")?.optString("lifeCycleStatus", status) ?: status
                val contentDetails = item.optJSONObject("contentDetails")
                val boundStreamId = contentDetails?.optString("boundStreamId", "") ?: ""
                val autoStartEnabled = contentDetails?.optBoolean("enableAutoStart", false) ?: false

                // Never reuse completed, revoked, or non-auto-start upcoming broadcasts
                val isHealthyActive = status == "active" && (lifeCycle == "live" || lifeCycle == "testing" || lifeCycle == "liveStarting")
                val isHealthyUpcoming = status == "upcoming" && autoStartEnabled && (lifeCycle == "ready" || lifeCycle == "created")
                if (id.isNotBlank() && (isHealthyActive || isHealthyUpcoming)) {
                    return OpenBroadcast(id, title, lifeCycle, boundStreamId)
                }
            }
        }
        return null
    }

    private fun createLiveBroadcast(
        accessToken: String,
        title: String,
        privacyStatus: String
    ): OpenBroadcast {
        val url = URL("https://www.googleapis.com/youtube/v3/liveBroadcasts?part=snippet,status,contentDetails")
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val scheduledStart = sdf.format(Date(System.currentTimeMillis() + 15_000L))
        val body = JSONObject().apply {
            put("snippet", JSONObject().apply {
                put("title", title)
                put("scheduledStartTime", scheduledStart)
            })
            put("status", JSONObject().apply {
                put("privacyStatus", privacyStatus)
                put("selfDeclaredMadeForKids", false)
            })
            put("contentDetails", JSONObject().apply {
                put("enableAutoStart", true)
                put("enableAutoStop", false)
                put("enableDvr", true)
                put("recordFromStart", true)
                put("latencyPreference", "normal")
                put("monitorStream", JSONObject().apply {
                    put("enableMonitorStream", false)
                })
            })
        }
        val item = performRequest("POST", url, accessToken, body)
        val id = item.optString("id", "")
        val createdTitle = item.optJSONObject("snippet")?.optString("title", title) ?: title
        val lifeCycle = item.optJSONObject("status")?.optString("lifeCycleStatus", "ready") ?: "ready"
        return OpenBroadcast(id, createdTitle, lifeCycle, "")
    }

    private fun performRequest(
        method: String,
        url: URL,
        accessToken: String,
        jsonBody: JSONObject?
    ): JSONObject {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
            if (method == "POST") {
                if (jsonBody != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                } else {
                    setFixedLengthStreamingMode(0)
                }
            }
        }
        return try {
            if (method == "POST" && jsonBody != null) {
                val payload = jsonBody.toString().toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(payload) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val apiMsg = try {
                    JSONObject(body).optJSONObject("error")?.optString("message", body) ?: body
                } catch (_: Exception) {
                    body.ifBlank { "HTTP $code" }
                }
                throw IOException("YouTube API error ($code): $apiMsg")
            }
            if (body.isBlank()) JSONObject() else JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }
}
