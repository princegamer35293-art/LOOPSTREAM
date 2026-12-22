package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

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

object YouTubeApiClient {

    suspend fun fetchMyChannel(accessToken: String): YouTubeChannelInfo = withContext(Dispatchers.IO) {
        val url = URL("https://www.googleapis.com/youtube/v3/channels?part=snippet,statistics&mine=true")
        val json = performGet(url, accessToken)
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
        val json = performGet(url, accessToken)
        val items = json.optJSONArray("items") ?: return@withContext null
        if (items.length() == 0) return@withContext null

        // Prefer the first active/ready reusable stream with an ingestion key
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

    private fun performGet(url: URL, accessToken: String): JSONObject {
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
        }
        return try {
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
            JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }
}
