package com.example.ui.components

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.StreamState
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioEmerald
import com.example.viewmodel.MainViewModel
import java.util.Locale

@Composable
fun StudioTab(
    viewModel: MainViewModel,
    activityProvider: () -> Activity?,
    onNeedsConsent: (android.app.PendingIntent) -> Unit,
    isServiceActive: Boolean,
    isEditable: Boolean
) {
    val context = LocalContext.current

    val streamState by viewModel.streamState.collectAsStateWithLifecycle()
    val loopCount by viewModel.loopCount.collectAsStateWithLifecycle()
    val elapsedSeconds by viewModel.elapsedSeconds.collectAsStateWithLifecycle()
    val restartCountdown by viewModel.restartCountdown.collectAsStateWithLifecycle()
    val currentVideoName by viewModel.currentVideoName.collectAsStateWithLifecycle()
    val reconnectCount by viewModel.reconnectCount.collectAsStateWithLifecycle()
    val sessionBytes by viewModel.sessionBytes.collectAsStateWithLifecycle()
    val currentBitrateKbps by viewModel.currentBitrateKbps.collectAsStateWithLifecycle()
    val bitrateHistory by viewModel.bitrateHistory.collectAsStateWithLifecycle()
    val videoFramesSent by viewModel.videoFramesSent.collectAsStateWithLifecycle()
    val audioFramesSent by viewModel.audioFramesSent.collectAsStateWithLifecycle()
    val streamResolution by viewModel.streamResolution.collectAsStateWithLifecycle()
    val streamFps by viewModel.streamFps.collectAsStateWithLifecycle()
    val batteryTemp by viewModel.batteryTemp.collectAsStateWithLifecycle()
    val batteryPct by viewModel.batteryPct.collectAsStateWithLifecycle()

    val connectedEmail by viewModel.connectedEmail.collectAsStateWithLifecycle()
    val youtubeChannelTitle by viewModel.youtubeChannelTitle.collectAsStateWithLifecycle()
    val youtubeChannelHandle by viewModel.youtubeChannelHandle.collectAsStateWithLifecycle()
    val youtubeSubscriberCount by viewModel.youtubeSubscriberCount.collectAsStateWithLifecycle()
    val youtubeWatchUrl by viewModel.youtubeWatchUrl.collectAsStateWithLifecycle()
    val youtubeLiveStatus by viewModel.youtubeLiveStatus.collectAsStateWithLifecycle()
    val youtubeConcurrentViewers by viewModel.youtubeConcurrentViewers.collectAsStateWithLifecycle()
    val youtubeStatusChecking by viewModel.youtubeStatusChecking.collectAsStateWithLifecycle()
    val broadcastTitle by viewModel.broadcastTitle.collectAsStateWithLifecycle()
    val broadcastPrivacy by viewModel.broadcastPrivacy.collectAsStateWithLifecycle()
    val authLoading by viewModel.authLoading.collectAsStateWithLifecycle()
    val authMessage by viewModel.authMessage.collectAsStateWithLifecycle()
    val signingSha1 by viewModel.signingSha1.collectAsStateWithLifecycle()

    val serverUrl by viewModel.serverUrl.collectAsStateWithLifecycle()
    val streamKey by viewModel.streamKey.collectAsStateWithLifecycle()
    val quality by viewModel.quality.collectAsStateWithLifecycle()
    val monthlyDataUsedBytes by viewModel.monthlyDataUsedBytes.collectAsStateWithLifecycle()
    val dataCapLimitGb by viewModel.dataCapLimitGb.collectAsStateWithLifecycle()

    var streamKeyVisible by remember { mutableStateOf(false) }
    var qualityExpanded by remember { mutableStateOf(false) }

    val pulseTransition = rememberInfiniteTransition(label = "live_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "pulse_alpha"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Live Hero Telemetry Card
        item {
            val statusColor = when (streamState) {
                StreamState.LIVE -> StudioEmerald
                StreamState.CONNECTING, StreamState.RECONNECTING, StreamState.RESTARTING_8H -> StudioAmber
                StreamState.ERROR, StreamState.PAUSED_DATA_CAP, StreamState.PAUSED_THERMAL -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val heroGradient = Brush.linearGradient(
                colors = listOf(
                    when (streamState) {
                        StreamState.LIVE -> Color(0xFF102A22)
                        StreamState.ERROR, StreamState.PAUSED_DATA_CAP, StreamState.PAUSED_THERMAL -> Color(0xFF33141B)
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    MaterialTheme.colorScheme.surface
                )
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Column(
                    modifier = Modifier
                        .background(heroGradient)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .alpha(if (streamState == StreamState.LIVE) pulseAlpha else 1f)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = streamState.name.replace('_', ' '),
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                color = statusColor
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (streamResolution.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "$streamResolution • ${streamFps}fps",
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "Loop #$loopCount",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Bitrate Sparkline Canvas
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0A0E16))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        if (bitrateHistory.size >= 2) {
                            val lineColor = if (streamState == StreamState.LIVE) StudioEmerald else MaterialTheme.colorScheme.secondary
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val maxVal = (bitrateHistory.maxOrNull() ?: 1000f).coerceAtLeast(300f) * 1.15f
                                val stepX = size.width / (bitrateHistory.size - 1).coerceAtLeast(1)
                                val path = Path()
                                val fillPath = Path()
                                bitrateHistory.forEachIndexed { idx, value ->
                                    val x = idx * stepX
                                    val y = size.height - (value / maxVal) * size.height
                                    if (idx == 0) {
                                        path.moveTo(x, y)
                                        fillPath.moveTo(x, size.height)
                                        fillPath.lineTo(x, y)
                                    } else {
                                        path.lineTo(x, y)
                                        fillPath.lineTo(x, y)
                                    }
                                    if (idx == bitrateHistory.lastIndex) {
                                        fillPath.lineTo(x, size.height)
                                        fillPath.close()
                                    }
                                }
                                drawPath(
                                    path = fillPath,
                                    brush = Brush.verticalGradient(
                                        listOf(lineColor.copy(alpha = 0.28f), Color.Transparent)
                                    )
                                )
                                drawPath(
                                    path = path,
                                    color = lineColor,
                                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                                )
                                drawLine(
                                    color = Color.White.copy(alpha = 0.08f),
                                    start = Offset(0f, size.height / 2f),
                                    end = Offset(size.width, size.height / 2f),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                        } else {
                            Text(
                                text = if (isServiceActive) "Sampling live bitrate..." else "Real-time upload bitrate graph appears when LIVE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        Text(
                            text = "$currentBitrateKbps kbps",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.TopEnd)
                        )
                    }

                    // KPI Grid
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KpiTile("Uptime", formatElapsed(elapsedSeconds), Modifier.weight(1f))
                        KpiTile("Session Data", formatMb(sessionBytes), Modifier.weight(1f))
                        KpiTile("Reconnects", "$reconnectCount", Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KpiTile("Video Frames", "$videoFramesSent", Modifier.weight(1f))
                        KpiTile("Audio Frames", "$audioFramesSent", Modifier.weight(1f))
                        KpiTile(
                            "Battery",
                            "$batteryPct% ${String.format(Locale.US, "%.1f°C", batteryTemp)}",
                            Modifier.weight(1f),
                            valueColor = if (batteryTemp > 45f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Playing: ${currentVideoName.ifBlank { "Idle" }}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val monthlyGb = (monthlyDataUsedBytes + sessionBytes) / (1024.0 * 1024.0 * 1024.0)
                            Text(
                                text = "8h Restart: ${formatCountdown(restartCountdown)} • Monthly: ${String.format(Locale.US, "%.2f", monthlyGb)}/${formatLimit(dataCapLimitGb)} GB",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isServiceActive) {
                            IconButton(
                                onClick = { viewModel.skipNextVideo() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("skip_next_button")
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_skip_next),
                                    contentDescription = "Skip to next video",
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Primary Start / Stop CTA
        item {
            Button(
                onClick = {
                    if (isServiceActive) viewModel.stopStream() else viewModel.startStream()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .testTag("start_stop_button"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isServiceActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                if (isServiceActive) {
                    Icon(painter = painterResource(id = R.drawable.ic_stop), contentDescription = null)
                } else {
                    Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isServiceActive) "Stop Live Stream" else "Start Live Stream",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 3. Google & YouTube Broadcast Studio Card
        item {
            val isConnected = connectedEmail.isNotBlank()
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_account_circle),
                                contentDescription = "Google Account",
                                tint = if (isConnected) StudioEmerald else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = if (isConnected && youtubeChannelTitle.isNotBlank()) youtubeChannelTitle else "YouTube Broadcast Studio",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isConnected) {
                                        val meta = listOfNotNull(
                                            youtubeChannelHandle.takeIf { it.isNotBlank() },
                                            youtubeSubscriberCount.takeIf { it.isNotBlank() }?.let { "$it subs" }
                                        ).joinToString(" • ")
                                        if (meta.isNotBlank()) "$connectedEmail • $meta" else connectedEmail
                                    } else {
                                        "Connect Gmail to auto-create a live broadcast & sync Stream Key"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (authLoading || youtubeStatusChecking) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                    }

                    // Custom Broadcast Title & Privacy
                    OutlinedTextField(
                        value = broadcastTitle,
                        onValueChange = { viewModel.updateBroadcastTitle(it) },
                        label = { Text("Live Broadcast Title") },
                        singleLine = true,
                        enabled = isEditable,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("public", "unlisted", "private").forEach { option ->
                            val selected = broadcastPrivacy.equals(option, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { if (isEditable) viewModel.updateBroadcastPrivacy(option) },
                                enabled = isEditable,
                                label = { Text(option.replaceFirstChar { it.uppercase() }) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (youtubeLiveStatus.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "YouTube: ${youtubeLiveStatus.uppercase()}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (youtubeLiveStatus.equals("live", true)) StudioEmerald else MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = "$youtubeConcurrentViewers watching",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = !authMessage.isNullOrBlank()) {
                        val msg = authMessage.orEmpty()
                        val needsSha1Copy = msg.contains("SHA-1", ignoreCase = true) ||
                            msg.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) ||
                            msg.contains("code 10", ignoreCase = true)
                        Surface(
                            color = if (needsSha1Copy) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (needsSha1Copy) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
                                )
                                if (needsSha1Copy) {
                                    OutlinedButton(
                                        onClick = {
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            if (cm != null) {
                                                cm.setPrimaryClip(ClipData.newPlainText("APK SHA-1", signingSha1))
                                                Toast.makeText(context, "Copied SHA-1: $signingSha1", Toast.LENGTH_LONG).show()
                                            }
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("copy_sha1_button")
                                    ) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_content_copy),
                                            contentDescription = "Copy APK SHA-1",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Copy APK SHA-1")
                                    }
                                }
                            }
                        }
                    }

                    if (!isConnected) {
                        Button(
                            onClick = {
                                val activity = activityProvider()
                                if (activity != null) {
                                    viewModel.connectGoogleAccount(activity, onNeedsConsent)
                                }
                            },
                            enabled = !authLoading && isEditable,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("connect_youtube_button")
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_account_circle),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Connect Google / YouTube")
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val activity = activityProvider()
                                    if (activity != null) {
                                        viewModel.fetchStreamKeyFromYouTube(activity, onNeedsConsent)
                                    }
                                },
                                enabled = !authLoading && isEditable,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("fetch_stream_key_button")
                            ) {
                                Text("Sync / Create Live")
                            }
                            OutlinedButton(
                                onClick = { viewModel.disconnectGoogleAccount() },
                                enabled = !authLoading && isEditable,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("disconnect_youtube_button")
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_logout),
                                    contentDescription = "Disconnect account",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Unlink")
                            }
                        }

                        if (youtubeWatchUrl.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(youtubeWatchUrl)))
                                        } catch (_: Exception) {
                                            Toast.makeText(context, "Could not open YouTube link", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("open_youtube_live_button")
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_live_tv),
                                        contentDescription = "Open Live on YouTube",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open Live", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, "$broadcastTitle\n$youtubeWatchUrl")
                                        }
                                        context.startActivity(Intent.createChooser(share, "Share Live Link"))
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_share),
                                        contentDescription = "Share live link",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val activity = activityProvider()
                                        if (activity != null) {
                                            viewModel.checkYouTubeBroadcastStatus(activity, onNeedsConsent)
                                        }
                                    },
                                    enabled = !youtubeStatusChecking,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_refresh),
                                        contentDescription = "Check YouTube live status",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    val activity = activityProvider()
                                    if (activity != null) {
                                        viewModel.createFreshYouTubeBroadcast(activity, onNeedsConsent)
                                    }
                                },
                                enabled = !authLoading && isEditable,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("fresh_youtube_live_button")
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_auto_fix),
                                    contentDescription = "Create fresh YouTube broadcast",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Replace Stuck Broadcast (Fresh Live)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        // 4. RTMPS Server & Quality Preset Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "YouTube RTMPS & Quality",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { viewModel.updateServerUrl(it) },
                        label = { Text("YouTube RTMPS Server URL") },
                        singleLine = true,
                        enabled = isEditable,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_url_input")
                    )
                    OutlinedTextField(
                        value = streamKey,
                        onValueChange = { viewModel.updateStreamKey(it) },
                        label = { Text("YouTube Stream Key") },
                        singleLine = true,
                        enabled = isEditable,
                        visualTransformation = if (streamKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { streamKeyVisible = !streamKeyVisible },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    painter = painterResource(id = if (streamKeyVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                                    contentDescription = "Toggle Stream Key"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stream_key_input")
                    )
                    Box {
                        OutlinedButton(
                            onClick = { if (isEditable) qualityExpanded = true },
                            enabled = isEditable,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "Preset: $quality",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(imageVector = Icons.Default.ArrowDropDown, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = qualityExpanded,
                            onDismissRequest = { qualityExpanded = false }
                        ) {
                            listOf(
                                "480p Quiz / Data Saver (700 kbps, 24 fps)",
                                "480p Standard (1500 kbps, 24 fps)",
                                "720p HD (2500 kbps, 30 fps)"
                            ).forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(preset) },
                                    onClick = {
                                        viewModel.updateQuality(preset)
                                        qualityExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatElapsed(sec: Long): String {
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    val s = sec % 60L
    return if (h > 0) String.format(Locale.US, "%dh %02dm %02ds", h, m, s)
    else String.format(Locale.US, "%02dm %02ds", m, s)
}

private fun formatCountdown(sec: Long): String {
    val h = sec / 3600L
    val m = (sec % 3600L) / 60L
    return String.format(Locale.US, "%dh %02dm", h, m)
}

private fun formatMb(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
    else String.format(Locale.US, "%.1f MB", mb)
}

private fun formatLimit(limit: Float): String =
    if (limit % 1f == 0f) limit.toInt().toString() else String.format(Locale.US, "%.1f", limit)
