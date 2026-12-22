package com.example.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.StreamState
import com.example.viewmodel.MainViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val context = LocalContext.current

    val serverUrl by viewModel.serverUrl.collectAsStateWithLifecycle()
    val streamKey by viewModel.streamKey.collectAsStateWithLifecycle()
    val quality by viewModel.quality.collectAsStateWithLifecycle()
    val infiniteLoop by viewModel.infiniteLoop.collectAsStateWithLifecycle()
    val shuffle by viewModel.shuffle.collectAsStateWithLifecycle()
    val autoRestart8h by viewModel.autoRestart8h.collectAsStateWithLifecycle()
    val dataCapEnabled by viewModel.dataCapEnabled.collectAsStateWithLifecycle()
    val dataCapLimitGb by viewModel.dataCapLimitGb.collectAsStateWithLifecycle()
    val monthlyDataUsedBytes by viewModel.monthlyDataUsedBytes.collectAsStateWithLifecycle()
    val quietHoursEnabled by viewModel.quietHoursEnabled.collectAsStateWithLifecycle()

    val playlistItems by viewModel.playlistItems.collectAsStateWithLifecycle()

    val streamState by viewModel.streamState.collectAsStateWithLifecycle()
    val loopCount by viewModel.loopCount.collectAsStateWithLifecycle()
    val elapsedSeconds by viewModel.elapsedSeconds.collectAsStateWithLifecycle()
    val restartCountdown by viewModel.restartCountdown.collectAsStateWithLifecycle()
    val currentVideoName by viewModel.currentVideoName.collectAsStateWithLifecycle()
    val reconnectCount by viewModel.reconnectCount.collectAsStateWithLifecycle()
    val sessionBytes by viewModel.sessionBytes.collectAsStateWithLifecycle()
    val batteryTemp by viewModel.batteryTemp.collectAsStateWithLifecycle()
    val batteryPct by viewModel.batteryPct.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()

    val connectedEmail by viewModel.connectedEmail.collectAsStateWithLifecycle()
    val youtubeChannelTitle by viewModel.youtubeChannelTitle.collectAsStateWithLifecycle()
    val youtubeChannelHandle by viewModel.youtubeChannelHandle.collectAsStateWithLifecycle()
    val youtubeSubscriberCount by viewModel.youtubeSubscriberCount.collectAsStateWithLifecycle()
    val youtubeWatchUrl by viewModel.youtubeWatchUrl.collectAsStateWithLifecycle()
    val authLoading by viewModel.authLoading.collectAsStateWithLifecycle()
    val authMessage by viewModel.authMessage.collectAsStateWithLifecycle()

    val isServiceActive = streamState == StreamState.LIVE ||
        streamState == StreamState.CONNECTING ||
        streamState == StreamState.RECONNECTING ||
        streamState == StreamState.RESTARTING_8H ||
        streamState == StreamState.PAUSED_DATA_CAP ||
        streamState == StreamState.PAUSED_SCHEDULE ||
        streamState == StreamState.PAUSED_LOW_NETWORK
    val isEditable = !isServiceActive

    var streamKeyVisible by remember { mutableStateOf(false) }
    var qualityExpanded by remember { mutableStateOf(false) }
    var dataCapInput by remember { mutableStateOf(dataCapLimitGb.toString()) }

    LaunchedEffect(dataCapLimitGb) {
        if (dataCapInput.toFloatOrNull() != dataCapLimitGb) {
            dataCapInput = if (dataCapLimitGb % 1f == 0f) {
                dataCapLimitGb.toInt().toString()
            } else {
                dataCapLimitGb.toString()
            }
        }
    }

    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            viewModel.addVideos(uris)
        }
    }

    val youtubeConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val activity = context.findActivity()
        if (activity != null) {
            if (result.resultCode == Activity.RESULT_OK) {
                viewModel.onYouTubeConsentResult(activity, result.data)
            } else {
                viewModel.onYouTubeConsentCancelled(activity, result.resultCode, result.data)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_live_tv),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "LoopStream Pro 24/7",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.testConnection() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("test_connection_button")
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_network_check),
                            contentDescription = "Test Connection",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = {
                            try {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                context.startActivity(intent)
                            }
                        },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_battery_charging_full),
                            contentDescription = "Disable Battery Optimization",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 0. Google Account & YouTube Channel Card
            item {
                val isConnected = connectedEmail.isNotBlank()
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isConnected) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        }
                    )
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_account_circle),
                                    contentDescription = "Google Account",
                                    tint = if (isConnected) Color(0xFF4CAF50) else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = if (isConnected && youtubeChannelTitle.isNotBlank()) {
                                            youtubeChannelTitle
                                        } else {
                                            "Google & YouTube Channel"
                                        },
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                    Text(
                                        text = if (isConnected) {
                                            val meta = listOfNotNull(
                                                youtubeChannelHandle.takeIf { it.isNotBlank() },
                                                youtubeSubscriberCount.takeIf { it.isNotBlank() }?.let { "$it subs" }
                                            ).joinToString(" • ")
                                            if (meta.isNotBlank()) "$connectedEmail\n$meta" else connectedEmail
                                        } else {
                                            "Connect your Gmail ID to link your YouTube channel, create an auto-start live broadcast & sync your Stream Key"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (authLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                        }

                        if (!authMessage.isNullOrBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = authMessage ?: "",
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        if (!isConnected) {
                            Button(
                                onClick = {
                                    val activity = context.findActivity()
                                    if (activity != null) {
                                        viewModel.connectGoogleAccount(activity) { pendingIntent ->
                                            youtubeConsentLauncher.launch(
                                                IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                            )
                                        }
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
                                Text("Connect Google / YouTube Account")
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val activity = context.findActivity()
                                        if (activity != null) {
                                            viewModel.fetchStreamKeyFromYouTube(activity) { pendingIntent ->
                                                youtubeConsentLauncher.launch(
                                                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                                )
                                            }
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
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(youtubeWatchUrl))
                                            context.startActivity(intent)
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "Could not open YouTube link", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("open_youtube_live_button")
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_live_tv),
                                        contentDescription = "Open Live on YouTube",
                                        tint = Color(0xFFFF1744),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Open Live on YouTube",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1. Telemetry Health Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = when (streamState) {
                            StreamState.LIVE -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                            StreamState.ERROR, StreamState.PAUSED_DATA_CAP -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(
                                            when (streamState) {
                                                StreamState.LIVE -> Color(0xFF4CAF50)
                                                StreamState.CONNECTING, StreamState.RECONNECTING, StreamState.RESTARTING_8H -> Color(0xFFFF9800)
                                                StreamState.ERROR, StreamState.PAUSED_DATA_CAP -> Color(0xFFF44336)
                                                else -> Color.Gray
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "State: ${streamState.name}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "Loop #$loopCount",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Uptime: ${elapsedSeconds / 60}m ${elapsedSeconds % 60}s", style = MaterialTheme.typography.bodySmall)
                            Text(text = "8h Restart in: ${restartCountdown / 3600}h ${(restartCountdown % 3600) / 60}m", style = MaterialTheme.typography.bodySmall)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Playing: ${if (currentVideoName.isBlank()) "None" else currentVideoName}",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = "Reconnects: $reconnectCount", style = MaterialTheme.typography.bodySmall)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val sessionMb = sessionBytes / (1024.0 * 1024.0)
                            val monthlyGb = (monthlyDataUsedBytes + sessionBytes) / (1024.0 * 1024.0 * 1024.0)
                            Text(text = "Session Data: ${String.format(Locale.US, "%.1f MB", sessionMb)}", style = MaterialTheme.typography.bodySmall)
                            Text(text = "Monthly Used: ${String.format(Locale.US, "%.2f", monthlyGb)} / $dataCapLimitGb GB", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Battery: $batteryPct% (${batteryTemp}°C)", style = MaterialTheme.typography.bodySmall)
                            if (batteryTemp > 45f) {
                                Text(text = "⚠️ Thermal Warning", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 2. Playlist Manager Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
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
                            Text(
                                text = "Playlist (${playlistItems.size} Videos)",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Button(
                                onClick = { videoPickerLauncher.launch(arrayOf("video/mp4", "video/*")) },
                                enabled = isEditable,
                                modifier = Modifier.testTag("add_mp4s_button")
                            ) {
                                Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add MP4s")
                            }
                        }

                        if (playlistItems.isEmpty()) {
                            Text(
                                text = "No videos added yet. Tap 'Add MP4s' to build your 24/7 playlist.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                playlistItems.forEachIndexed { index, item ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(text = "${index + 1}.", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = item.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.removeVideo(index) },
                                                enabled = isEditable,
                                                modifier = Modifier.minimumInteractiveComponentSize()
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = "Remove video",
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Looping & Shuffle Toggles
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Infinite Loop", style = MaterialTheme.typography.bodyMedium)
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = infiniteLoop,
                                    onCheckedChange = { viewModel.updateInfiniteLoop(it) },
                                    enabled = isEditable
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Shuffle", style = MaterialTheme.typography.bodyMedium)
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = shuffle,
                                    onCheckedChange = { viewModel.updateShuffle(it) },
                                    enabled = isEditable
                                )
                            }
                        }
                    }
                }
            }

            // 3. RTMPS Stream Configuration & Quality
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "YouTube RTMPS & Quality",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.primary
                        )

                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { viewModel.updateServerUrl(it) },
                            label = { Text("YouTube RTMPS Server URL") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("server_url_input"),
                            singleLine = true,
                            enabled = isEditable
                        )

                        OutlinedTextField(
                            value = streamKey,
                            onValueChange = { viewModel.updateStreamKey(it) },
                            label = { Text("YouTube Stream Key") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("stream_key_input"),
                            singleLine = true,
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
                            enabled = isEditable
                        )

                        // Quality Preset Dropdown
                        Box {
                            OutlinedButton(
                                onClick = { if (isEditable) qualityExpanded = true },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = isEditable
                            ) {
                                Text(
                                    text = "Quality Preset: $quality",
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
                                DropdownMenuItem(
                                    text = { Text("480p Quiz / Data Saver (700 kbps, 24 fps)") },
                                    onClick = {
                                        viewModel.updateQuality("480p Quiz / Data Saver (700 kbps, 24 fps)")
                                        qualityExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("480p Standard (1500 kbps, 24 fps)") },
                                    onClick = {
                                        viewModel.updateQuality("480p Standard (1500 kbps, 24 fps)")
                                        qualityExpanded = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("720p HD (2500 kbps, 30 fps)") },
                                    onClick = {
                                        viewModel.updateQuality("720p HD (2500 kbps, 30 fps)")
                                        qualityExpanded = false
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Auto-Restart Every 8 Hours", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = autoRestart8h,
                                onCheckedChange = { viewModel.updateAutoRestart8h(it) },
                                enabled = isEditable
                            )
                        }
                    }
                }
            }

            // 4. Data Safety Guard & Schedule Controls
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Data Safety Guard & Schedule",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Enable Monthly Data Cap Guard", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = dataCapEnabled,
                                onCheckedChange = { viewModel.updateDataCapEnabled(it) },
                                enabled = isEditable
                            )
                        }

                        if (dataCapEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = dataCapInput,
                                    onValueChange = {
                                        dataCapInput = it
                                        it.toFloatOrNull()?.takeIf { limit -> limit > 0f }?.let { limit ->
                                            viewModel.updateDataCapLimitGb(limit)
                                        }
                                    },
                                    label = { Text("Monthly Limit (GB)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    enabled = isEditable
                                )
                                Button(
                                    onClick = { viewModel.resetCounters() },
                                    enabled = isEditable
                                ) {
                                    Text("Reset Counter")
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Quiet Hours Schedule (01:00 - 07:00)", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = quietHoursEnabled,
                                onCheckedChange = { viewModel.updateQuietHours(it, 1, 0, 7, 0) },
                                enabled = isEditable
                            )
                        }
                    }
                }
            }

            // 5. Prominent Start / Stop Action Button
            item {
                Button(
                    onClick = {
                        if (isServiceActive) {
                            viewModel.stopStream()
                        } else {
                            viewModel.startStream()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("start_stop_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isServiceActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (isServiceActive) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_stop),
                            contentDescription = null
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isServiceActive) "Stop Live Stream" else "Start Live Stream",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            item {
                OutlinedButton(
                    onClick = {
                        try {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(painter = painterResource(id = R.drawable.ic_battery_charging_full), contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Disable Battery Optimization (Prevent OS Kill)")
                }
            }

            // 6. Mini Debug Console Log
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F1423))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Live Debug Console",
                                color = Color.LightGray,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = ClipData.newPlainText("LoopStream Logs", logs.joinToString("\n"))
                                    clipboard.setPrimaryClip(clip)
                                    Toast.makeText(context, "Logs copied to clipboard", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_content_copy),
                                    contentDescription = "Copy Logs",
                                    tint = Color.LightGray,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF05070B), RoundedCornerShape(8.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(logs) { _, log ->
                                Text(
                                    text = log,
                                    color = Color(0xFF00FF66),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
