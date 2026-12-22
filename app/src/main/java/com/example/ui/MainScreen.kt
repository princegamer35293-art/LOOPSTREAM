package com.example.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.StreamState
import com.example.ui.components.AiGuardianTab
import com.example.ui.components.ConsoleTab
import com.example.ui.components.PlaylistTab
import com.example.ui.components.ScheduleTab
import com.example.ui.components.StudioTab
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioEmerald
import com.example.viewmodel.MainViewModel

private enum class AppTab(val label: String, val iconRes: Int) {
    STUDIO("Studio", R.drawable.ic_live_tv),
    PLAYLIST("Playlist", R.drawable.ic_playlist_video),
    AI("AI", R.drawable.ic_auto_fix),
    SCHEDULE("Guards", R.drawable.ic_schedule),
    CONSOLE("Console", R.drawable.ic_terminal)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    var currentTab by remember { mutableStateOf(AppTab.STUDIO) }

    val streamState by viewModel.streamState.collectAsStateWithLifecycle()
    val playlistItems by viewModel.playlistItems.collectAsStateWithLifecycle()
    val isServiceActive = streamState == StreamState.LIVE ||
        streamState == StreamState.CONNECTING ||
        streamState == StreamState.RECONNECTING ||
        streamState == StreamState.RESTARTING_8H ||
        streamState == StreamState.PAUSED_DATA_CAP ||
        streamState == StreamState.PAUSED_SCHEDULE ||
        streamState == StreamState.PAUSED_THERMAL ||
        streamState == StreamState.PAUSED_LOW_NETWORK
    val isEditable = !isServiceActive

    // Navigate back to Studio tab before exiting
    BackHandler(enabled = currentTab != AppTab.STUDIO) {
        currentTab = AppTab.STUDIO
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

    val onNeedsConsent: (android.app.PendingIntent) -> Unit = { pendingIntent ->
        youtubeConsentLauncher.launch(
            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_live_tv),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "LoopStream Pro",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            color = when (streamState) {
                                StreamState.LIVE -> StudioEmerald.copy(alpha = 0.18f)
                                StreamState.CONNECTING, StreamState.RECONNECTING -> StudioAmber.copy(alpha = 0.2f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when (streamState) {
                                                StreamState.LIVE -> StudioEmerald
                                                StreamState.CONNECTING, StreamState.RECONNECTING -> StudioAmber
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (streamState == StreamState.LIVE) "LIVE" else "24/7",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (streamState == StreamState.LIVE) StudioEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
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
                            contentDescription = "Test RTMPS Connection",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                    IconButton(
                        onClick = {
                            try {
                                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                } catch (_: Exception) {
                                    android.widget.Toast.makeText(context, "Open Settings → Battery to disable optimization.", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_battery_charging_full),
                            contentDescription = "Disable Battery Optimization",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                windowInsets = WindowInsets.navigationBars
            ) {
                AppTab.entries.forEach { tab ->
                    val selected = currentTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { currentTab = tab },
                        icon = {
                            if (tab == AppTab.PLAYLIST && playlistItems.isNotEmpty()) {
                                BadgedBox(
                                    badge = {
                                        Badge { Text("${playlistItems.size}") }
                                    }
                                ) {
                                    Icon(
                                        painter = painterResource(id = tab.iconRes),
                                        contentDescription = tab.label,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            } else {
                                Icon(
                                    painter = painterResource(id = tab.iconRes),
                                    contentDescription = tab.label,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            AnimatedContent(
                targetState = currentTab,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "tab_content"
            ) { tab ->
                when (tab) {
                    AppTab.STUDIO -> StudioTab(
                        viewModel = viewModel,
                        activityProvider = { context.findActivity() },
                        onNeedsConsent = onNeedsConsent,
                        isServiceActive = isServiceActive,
                        isEditable = isEditable
                    )
                    AppTab.PLAYLIST -> PlaylistTab(
                        viewModel = viewModel,
                        isEditable = isEditable,
                        onAddVideos = { videoPickerLauncher.launch(arrayOf("video/mp4", "video/*")) }
                    )
                    AppTab.AI -> AiGuardianTab(viewModel = viewModel)
                    AppTab.SCHEDULE -> ScheduleTab(
                        viewModel = viewModel,
                        isEditable = isEditable
                    )
                    AppTab.CONSOLE -> ConsoleTab(viewModel = viewModel)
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
