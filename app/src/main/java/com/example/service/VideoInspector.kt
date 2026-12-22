package com.example.service

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class VideoMeta(
    val durationSec: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val isH264: Boolean = true,
    val hasAacAudio: Boolean = false,
    val videoMime: String = "",
    val inspected: Boolean = false
) {
    fun encode(): String = "$durationSec|$width|$height|$isH264|$hasAacAudio|$videoMime|$inspected"

    fun summaryText(): String {
        if (!inspected) return "Checking format..."
        val res = if (width > 0 && height > 0) "${width}x${height}" else "Unknown"
        val dur = formatDuration(durationSec)
        val vLabel = if (isH264) "H.264 ✓" else "Unsupported ($videoMime)"
        val aLabel = if (hasAacAudio) "AAC ✓" else "Silent AAC"
        return "$res • $dur • $vLabel • $aLabel"
    }

    companion object {
        fun decode(raw: String): VideoMeta {
            if (raw.isBlank()) return VideoMeta()
            val parts = raw.split("|")
            if (parts.size < 7) return VideoMeta()
            return VideoMeta(
                durationSec = parts[0].toLongOrNull() ?: 0L,
                width = parts[1].toIntOrNull() ?: 0,
                height = parts[2].toIntOrNull() ?: 0,
                isH264 = parts[3].toBooleanStrictOrNull() ?: true,
                hasAacAudio = parts[4].toBooleanStrictOrNull() ?: false,
                videoMime = parts[5],
                inspected = parts[6].toBooleanStrictOrNull() ?: false
            )
        }

        fun formatDuration(totalSec: Long): String {
            if (totalSec <= 0L) return "0:00"
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return if (h > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(Locale.US, "%d:%02d", m, s)
            }
        }
    }
}

object VideoInspector {
    suspend fun inspect(context: Context, uriString: String): VideoMeta = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                extractor.setDataSource(pfd.fileDescriptor)
            } ?: return@withContext VideoMeta(inspected = true, isH264 = false, videoMime = "unreadable")

            var durationUs = 0L
            var width = 0
            var height = 0
            var videoMime = ""
            var isH264 = false
            var hasAac = false

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    val d = try { fmt.getLong(MediaFormat.KEY_DURATION) } catch (_: Exception) { 0L }
                    if (d > durationUs) durationUs = d
                }
                if (mime.startsWith("video/") && videoMime.isBlank()) {
                    videoMime = mime
                    isH264 = mime.equals("video/avc", ignoreCase = true)
                    width = if (fmt.containsKey(MediaFormat.KEY_WIDTH)) {
                        try { fmt.getInteger(MediaFormat.KEY_WIDTH) } catch (_: Exception) { 0 }
                    } else 0
                    height = if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        try { fmt.getInteger(MediaFormat.KEY_HEIGHT) } catch (_: Exception) { 0 }
                    } else 0
                } else if (mime.equals("audio/mp4a-latm", ignoreCase = true)) {
                    hasAac = true
                }
            }

            VideoMeta(
                durationSec = durationUs / 1_000_000L,
                width = width,
                height = height,
                isH264 = isH264,
                hasAacAudio = hasAac,
                videoMime = videoMime.ifBlank { "none" },
                inspected = true
            )
        } catch (_: Exception) {
            VideoMeta(inspected = true, isH264 = false, videoMime = "error")
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}
