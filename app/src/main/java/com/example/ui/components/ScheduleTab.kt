package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioEmerald
import com.example.viewmodel.MainViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleTab(
    viewModel: MainViewModel,
    isEditable: Boolean
) {
    val context = LocalContext.current

    val dataCapEnabled by viewModel.dataCapEnabled.collectAsStateWithLifecycle()
    val dataCapLimitGb by viewModel.dataCapLimitGb.collectAsStateWithLifecycle()
    val dailyDataUsedBytes by viewModel.dailyDataUsedBytes.collectAsStateWithLifecycle()
    val monthlyDataUsedBytes by viewModel.monthlyDataUsedBytes.collectAsStateWithLifecycle()
    val sessionBytes by viewModel.sessionBytes.collectAsStateWithLifecycle()
    val quality by viewModel.quality.collectAsStateWithLifecycle()

    val quietHoursEnabled by viewModel.quietHoursEnabled.collectAsStateWithLifecycle()
    val quietStartHour by viewModel.quietStartHour.collectAsStateWithLifecycle()
    val quietStartMinute by viewModel.quietStartMinute.collectAsStateWithLifecycle()
    val quietEndHour by viewModel.quietEndHour.collectAsStateWithLifecycle()
    val quietEndMinute by viewModel.quietEndMinute.collectAsStateWithLifecycle()

    val autoRestart8h by viewModel.autoRestart8h.collectAsStateWithLifecycle()
    val thermalGuardEnabled by viewModel.thermalGuardEnabled.collectAsStateWithLifecycle()
    val batteryTemp by viewModel.batteryTemp.collectAsStateWithLifecycle()
    val batteryPct by viewModel.batteryPct.collectAsStateWithLifecycle()

    var dataCapInput by remember { mutableStateOf(dataCapLimitGb.toString()) }
    var editingStartTime by remember { mutableStateOf(false) }
    var editingEndTime by remember { mutableStateOf(false) }

    LaunchedEffect(dataCapLimitGb) {
        if (dataCapInput.toFloatOrNull() != dataCapLimitGb) {
            dataCapInput = if (dataCapLimitGb % 1f == 0f) dataCapLimitGb.toInt().toString() else dataCapLimitGb.toString()
        }
    }

    if (editingStartTime || editingEndTime) {
        val state = rememberTimePickerState(
            initialHour = if (editingStartTime) quietStartHour else quietEndHour,
            initialMinute = if (editingStartTime) quietStartMinute else quietEndMinute,
            is24Hour = true
        )
        AlertDialog(
            onDismissRequest = {
                editingStartTime = false
                editingEndTime = false
            },
            title = { Text(if (editingStartTime) "Quiet Hours Start" else "Quiet Hours End") },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (editingStartTime) {
                            viewModel.updateQuietHours(quietHoursEnabled, state.hour, state.minute, quietEndHour, quietEndMinute)
                        } else {
                            viewModel.updateQuietHours(quietHoursEnabled, quietStartHour, quietStartMinute, state.hour, state.minute)
                        }
                        editingStartTime = false
                        editingEndTime = false
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        editingStartTime = false
                        editingEndTime = false
                    }
                ) { Text("Cancel") }
            }
        )
    }

    val monthlyGb = (monthlyDataUsedBytes + sessionBytes) / (1024.0 * 1024.0 * 1024.0)
    val dailyMb = (dailyDataUsedBytes + sessionBytes) / (1024.0 * 1024.0)
    val progress = if (dataCapLimitGb > 0f) (monthlyGb / dataCapLimitGb).toFloat().coerceIn(0f, 1f) else 0f
    val estBitrateKbps = when {
        quality.contains("700 kbps") -> 764.0
        quality.contains("1500 kbps") -> 1596.0
        else -> 2628.0
    }
    val gbPerHour = (estBitrateKbps * 1000.0 / 8.0 * 3600.0) / (1024.0 * 1024.0 * 1024.0)
    val remainingGb = (dataCapLimitGb - monthlyGb).coerceAtLeast(0.0)
    val estHoursLeft = if (gbPerHour > 0) remainingGb / gbPerHour else 0.0

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Data Safety Guard Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Data Safety Guard",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Switch(
                            checked = dataCapEnabled,
                            onCheckedChange = { viewModel.updateDataCapEnabled(it) },
                            enabled = isEditable
                        )
                    }

                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),
                        color = when {
                            progress > 0.9f -> MaterialTheme.colorScheme.error
                            progress > 0.7f -> StudioAmber
                            else -> StudioEmerald
                        },
                        trackColor = MaterialTheme.colorScheme.surface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val formattedCap = if (dataCapLimitGb % 1f == 0f) {
                            dataCapLimitGb.toInt().toString()
                        } else {
                            String.format(Locale.US, "%.1f", dataCapLimitGb)
                        }
                        Text(
                            text = "Monthly: ${String.format(Locale.US, "%.2f", monthlyGb)} / $formattedCap GB",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Today: ${String.format(Locale.US, "%.1f MB", dailyMb)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text(
                        text = "Estimated streaming left at current preset: ~${String.format(Locale.US, "%.1f", estHoursLeft)} hours",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (dataCapEnabled) {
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
                            singleLine = true,
                            enabled = isEditable,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.resetDailyCounter() },
                            enabled = isEditable,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) { Text("Reset Daily") }
                        OutlinedButton(
                            onClick = { viewModel.resetMonthlyCounter() },
                            enabled = isEditable,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) { Text("Reset Monthly") }
                    }
                }
            }
        }

        // 2. Quiet Hours Schedule Card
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Quiet Hours Schedule",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "Auto-pause streaming daily during selected hours",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = quietHoursEnabled,
                            onCheckedChange = {
                                viewModel.updateQuietHours(it, quietStartHour, quietStartMinute, quietEndHour, quietEndMinute)
                            },
                            enabled = isEditable
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { editingStartTime = true },
                            enabled = isEditable,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("Start: ${String.format(Locale.US, "%02d:%02d", quietStartHour, quietStartMinute)}")
                        }
                        OutlinedButton(
                            onClick = { editingEndTime = true },
                            enabled = isEditable,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Text("End: ${String.format(Locale.US, "%02d:%02d", quietEndHour, quietEndMinute)}")
                        }
                    }
                }
            }
        }

        // 3. 24/7 Stability & Thermal Protection Card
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
                        text = "24/7 Reliability & Thermal Guard",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.secondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Restart Every 8 Hours", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Prevents YouTube long-session stalls",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = autoRestart8h,
                            onCheckedChange = { viewModel.updateAutoRestart8h(it) },
                            enabled = isEditable
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Thermal Auto-Pause Guard", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Pauses at 48°C, resumes at 42°C (now ${String.format(Locale.US, "%.1f°C", batteryTemp)}, $batteryPct%)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (batteryTemp > 45f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = thermalGuardEnabled,
                            onCheckedChange = { viewModel.updateThermalGuardEnabled(it) },
                            enabled = isEditable
                        )
                    }

                    OutlinedButton(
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
                                    Toast.makeText(context, "Open Settings → Battery to disable optimization.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_battery_charging_full),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Disable Battery Optimization")
                    }

                    OutlinedButton(
                        onClick = {
                            try {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                Toast.makeText(context, "Open Settings → Apps → LoopStream Pro.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Allow Background Activity (App Info)")
                    }
                    Text(
                        text = "Tip (Oppo/Realme/Vivo/Xiaomi): App Info -> Battery usage -> Allow background activity & Lock app in Recents.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
