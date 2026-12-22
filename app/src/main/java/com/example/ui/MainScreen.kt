package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.service.StreamState
import com.example.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val context = LocalContext.current

    val serverUrl by viewModel.serverUrl.collectAsState()
    val streamKey by viewModel.streamKey.collectAsState()
    val quality by viewModel.quality.collectAsState()
    val infiniteLoop by viewModel.infiniteLoop.collectAsState()
    val shuffle by viewModel.shuffle.collectAsState()
    val autoRestart8h by viewModel.autoRestart8h.collectAsState()
    val dataCapEnabled by viewModel.dataCapEnabled.collectAsState()
    val dataCapLimitGb by viewModel.dataCapLimitGb.collectAsState()
    val monthlyDataUsedBytes by viewModel.monthlyDataUsedBytes.collectAsState()
    val quietHoursEnabled by viewModel.quietHoursEnabled.collectAsState()

    val playlistItems by viewModel.playlistItems.collectAsState()

    val streamState by viewModel.streamState.collectAsState()
    val loopCount by viewModel.loopCount.collectAsState()
    val elapsedSeconds by viewModel.elapsedSeconds.collectAsState()
    val restartCountdown by viewModel.restartCountdown.collectAsState()
    val currentVideoName by viewModel.currentVideoName.collectAsState()
    val reconnectCount by viewModel.reconnectCount.collectAsState()
    val sessionBytes by viewModel.sessionBytes.collectAsState()
    val batteryTemp by viewModel.batteryTemp.collectAsState()
    val batteryPct by viewModel.batteryPct.collectAsState()
    val logs by viewModel.logs.collectAsState()

    var streamKeyVisible by remember { mutableStateOf(false) }
    var qualityExpanded by remember { mutableStateOf(false) }
    var dataCapInput by remember { mutableStateOf(dataCapLimitGb.toString()) }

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
                        modifier = Modifier.minimumInteractiveComponentSize()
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

                        Divider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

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
                            Text(text = "Playing: ${if (currentVideoName.isBlank()) "None" else currentVideoName}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text(text = "Reconnects: $reconnectCount", style = MaterialTheme.typography.bodySmall)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val sessionMb = sessionBytes / (1024.0 * 1024.0)
                            val monthlyGb = (monthlyDataUsedBytes + sessionBytes) / (1024.0 * 1024.0 * 1024.0)
                            Text(text = "Session Data: ${String.format("%.1f MB", sessionMb)}", style = MaterialTheme.typography.bodySmall)
                            Text(text = "Monthly Used: ${String.format("%.2f", monthlyGb)} / $dataCapLimitGb GB", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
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
                                enabled = streamState == StreamState.IDLE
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
                                                Text(text = item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                            }
                                            IconButton(
                                                onClick = { viewModel.removeVideo(index) },
                                                enabled = streamState == StreamState.IDLE,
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
                                    enabled = streamState == StreamState.IDLE
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Shuffle", style = MaterialTheme.typography.bodyMedium)
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = shuffle,
                                    onCheckedChange = { viewModel.updateShuffle(it) },
                                    enabled = streamState == StreamState.IDLE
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
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = streamState == StreamState.IDLE
                        )

                        OutlinedTextField(
                            value = streamKey,
                            onValueChange = { viewModel.updateStreamKey(it) },
                            label = { Text("YouTube Stream Key") },
                            modifier = Modifier.fillMaxWidth(),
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
                            enabled = streamState == StreamState.IDLE
                        )

                        // Quality Preset Dropdown
                        Box {
                            OutlinedButton(
                                onClick = { if (streamState == StreamState.IDLE) qualityExpanded = true },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = streamState == StreamState.IDLE
                            ) {
                                Text("Quality Preset: $quality")
                                Spacer(modifier = Modifier.weight(1f))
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
                                enabled = streamState == StreamState.IDLE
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
                                enabled = streamState == StreamState.IDLE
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
                                        it.toFloatOrNull()?.let { limit -> viewModel.updateDataCapLimitGb(limit) }
                                    },
                                    label = { Text("Monthly Limit (GB)") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    enabled = streamState == StreamState.IDLE
                                )
                                Button(
                                    onClick = { viewModel.resetCounters() },
                                    enabled = streamState == StreamState.IDLE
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
                                enabled = streamState == StreamState.IDLE
                            )
                        }
                    }
                }
            }

            // 5. Prominent Start / Stop Action Button
            item {
                val isStreaming = streamState == StreamState.LIVE || streamState == StreamState.CONNECTING || streamState == StreamState.RECONNECTING || streamState == StreamState.RESTARTING_8H
                Button(
                    onClick = {
                        if (isStreaming) {
                            viewModel.stopStream()
                        } else {
                            viewModel.startStream()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isStreaming) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (isStreaming) {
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
                        text = if (isStreaming) "Stop Live Stream" else "Start Live Stream",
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
