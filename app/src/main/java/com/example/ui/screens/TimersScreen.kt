package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.model.HardwareTimer
import com.example.ui.theme.MonoFontFamily

private val DAY_LABELS = listOf("S", "M", "T", "W", "T", "F", "S")

@Composable
fun TimersScreen(
    globalTimersEnabled: Boolean,
    timers: List<HardwareTimer>,
    isLoading: Boolean,
    savingTimerId: Int?,
    onFetchTimers: () -> Unit,
    onToggleGlobalTimers: (Boolean) -> Unit,
    onSaveTimer: (HardwareTimer) -> Unit,
    modifier: Modifier = Modifier
) {
    var showActiveOnly by remember { mutableStateOf(false) }
    var editingTimer by remember { mutableStateOf<HardwareTimer?>(null) }

    LaunchedEffect(Unit) {
        onFetchTimers()
    }

    val activeCount = remember(timers) { timers.count { it.enable } }
    val displayedTimers = remember(timers, showActiveOnly) {
        if (showActiveOnly) timers.filter { it.enable } else timers
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Master Hardware Timers Control Card
            item(key = "timers_header") {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Schedule,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = stringResource(R.string.timers_title),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = stringResource(R.string.timers_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            IconButton(
                                onClick = onFetchTimers,
                                modifier = Modifier.testTag("timers_refresh_button")
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = stringResource(R.string.timers_refresh_cd)
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = stringResource(R.string.timers_master_label),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "$activeCount of 16 timers enabled",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = globalTimersEnabled,
                                    onCheckedChange = onToggleGlobalTimers,
                                    modifier = Modifier.testTag("timers_master_switch")
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !showActiveOnly,
                                onClick = { showActiveOnly = false },
                                label = { Text("All Slots (16)") },
                                modifier = Modifier.testTag("filter_timers_all")
                            )
                            FilterChip(
                                selected = showActiveOnly,
                                onClick = { showActiveOnly = true },
                                label = { Text("Active ($activeCount)") },
                                modifier = Modifier.testTag("filter_timers_active")
                            )
                        }
                    }
                }
            }

            if (displayedTimers.isEmpty()) {
                item(key = "empty_active") {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = "No active hardware timers",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Switch to All Slots (16) and tap any timer to schedule automatic Turn On or Turn Off times.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(displayedTimers, key = { it.id }) { timer ->
                    TimerSlotCard(
                        timer = timer,
                        isSaving = savingTimerId == timer.id,
                        onToggleEnable = { enabled ->
                            val updatedDays = if (enabled && timer.days == "0000000") "1111111" else timer.days
                            onSaveTimer(timer.copy(enable = enabled, days = updatedDays))
                        },
                        onClickEdit = { editingTimer = timer }
                    )
                }
            }

            item(key = "timers_bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    editingTimer?.let { timer ->
        TimerEditorDialog(
            timer = timer,
            onDismiss = { editingTimer = null },
            onSave = { updated ->
                onSaveTimer(updated)
                editingTimer = null
            }
        )
    }
}

@Composable
private fun TimerSlotCard(
    timer: HardwareTimer,
    isSaving: Boolean,
    onToggleEnable: (Boolean) -> Unit,
    onClickEdit: () -> Unit
) {
    val isActionOn = timer.action == HardwareTimer.ACTION_ON
    val isBlinkAction = timer.isBlinkOrRuleAction
    val actionLabel = when (timer.action) {
        HardwareTimer.ACTION_ON -> stringResource(R.string.timer_action_on)
        HardwareTimer.ACTION_TOGGLE -> "Toggle"
        HardwareTimer.ACTION_BLINK_OR_RULE -> "Blink / Rule"
        else -> stringResource(R.string.timer_action_off)
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (timer.enable && isBlinkAction) MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
            else if (timer.enable) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClickEdit)
            .testTag("timer_card_${timer.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = timer.time,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (timer.enable) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = when {
                            isBlinkAction -> MaterialTheme.colorScheme.errorContainer
                            isActionOn -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PowerSettingsNew,
                                contentDescription = null,
                                tint = when {
                                    isBlinkAction -> MaterialTheme.colorScheme.error
                                    isActionOn -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    isBlinkAction -> MaterialTheme.colorScheme.onErrorContainer
                                    isActionOn -> MaterialTheme.colorScheme.onPrimaryContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    Text(
                        text = "#${timer.id}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // 7-day indicator row (SMTWTFS)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    DAY_LABELS.forEachIndexed { index, label ->
                        val activeDay = timer.days.getOrNull(index) == '1'
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (activeDay && timer.enable) MaterialTheme.colorScheme.secondaryContainer
                                    else if (activeDay) MaterialTheme.colorScheme.surfaceContainerHighest
                                    else MaterialTheme.colorScheme.surfaceContainerLow
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (activeDay && timer.enable) MaterialTheme.colorScheme.secondary
                                else if (activeDay) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                        }
                    }
                }
            }

            if (isSaving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Switch(
                    checked = timer.enable,
                    onCheckedChange = onToggleEnable,
                    modifier = Modifier.testTag("timer_switch_${timer.id}")
                )
            }
        }
    }
}

@Composable
private fun TimerEditorDialog(
    timer: HardwareTimer,
    onDismiss: () -> Unit,
    onSave: (HardwareTimer) -> Unit
) {
    val parsedParts = remember(timer.time) { timer.time.split(":") }
    var hour by remember(timer) { mutableIntStateOf(parsedParts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7) }
    var minute by remember(timer) { mutableIntStateOf(parsedParts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0) }
    var enabled by remember(timer) { mutableStateOf(true) }
    var action by remember(timer) { mutableIntStateOf(timer.action.coerceIn(0, 1)) }
    var daysState by remember(timer) {
        val initial = if (timer.days == "0000000") "1111111" else timer.days
        mutableStateOf(initial.padEnd(7, '0').take(7).map { it == '1' })
    }

    val formattedTime = "%02d:%02d".format(hour, minute)
    val daysString = daysState.joinToString("") { if (it) "1" else "0" }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 16.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.timer_edit_title, timer.id),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        modifier = Modifier.testTag("editor_timer_enable")
                    )
                }

                // Time stepper (24h HH:MM)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TimeStepperColumn(
                            label = "Hour",
                            value = "%02d".format(hour),
                            onIncrement = { hour = (hour + 1) % 24 },
                            onDecrement = { hour = (hour + 23) % 24 },
                            tagPrefix = "hour"
                        )
                        Text(
                            text = ":",
                            style = MaterialTheme.typography.displaySmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                        TimeStepperColumn(
                            label = "Minute",
                            value = "%02d".format(minute),
                            onIncrement = { minute = (minute + 5) % 60 },
                            onDecrement = { minute = (minute + 55) % 60 },
                            tagPrefix = "minute"
                        )
                    }
                }

                // Action selector (0=Off, 1=On)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ActionOptionCard(
                        label = stringResource(R.string.timer_action_on),
                        selected = action == 1,
                        onClick = { action = 1 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("editor_action_on")
                    )
                    ActionOptionCard(
                        label = stringResource(R.string.timer_action_off),
                        selected = action == 0,
                        onClick = { action = 0 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("editor_action_off")
                    )
                }

                // Days of week (SMTWTFS)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Repeat Days",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { daysState = List(7) { true } }) {
                                Text("Daily", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = { daysState = listOf(false, true, true, true, true, true, false) }) {
                                Text("Weekdays", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        DAY_LABELS.forEachIndexed { idx, letter ->
                            val isDaySelected = daysState[idx]
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isDaySelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isDaySelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        daysState = daysState.toMutableList().also { it[idx] = !it[idx] }
                                    }
                                    .testTag("editor_day_$idx")
                                    .semantics { contentDescription = "Toggle day $letter" },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = letter,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isDaySelected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Preview raw Tasmota command payload
                Text(
                    text = "Timer${timer.id} {\"Enable\":${if (enabled) 1 else 0},\"Mode\":0,\"Time\":\"$formattedTime\",\"Days\":\"$daysString\",\"Action\":$action}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("editor_cancel_button")
                    ) {
                        Text(stringResource(R.string.timer_cancel))
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = {
                            onSave(
                                HardwareTimer(
                                    id = timer.id,
                                    enable = enabled,
                                    mode = 0,
                                    time = formattedTime,
                                    days = daysString,
                                    action = action
                                )
                            )
                        },
                        modifier = Modifier.testTag("editor_save_button")
                    ) {
                        Text(stringResource(R.string.timer_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeStepperColumn(
    label: String,
    value: String,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    tagPrefix: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        IconButton(
            onClick = onIncrement,
            modifier = Modifier.testTag("editor_${tagPrefix}_inc")
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = "Increase $label"
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.displaySmall.copy(fontFamily = MonoFontFamily),
            color = MaterialTheme.colorScheme.onSurface
        )
        IconButton(
            onClick = onDecrement,
            modifier = Modifier.testTag("editor_${tagPrefix}_dec")
        ) {
            Icon(
                imageVector = Icons.Filled.Remove,
                contentDescription = "Decrease $label"
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ActionOptionCard(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .height(48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
