package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.network.SolarTimerConflictWarning
import com.example.work.CircadianSchedule

@Composable
fun CircadianCard(
    circadianEnabled: Boolean,
    sunTimersEnabled: Boolean,
    isUpdatingSunTimers: Boolean,
    pendingSolarTimerWarning: SolarTimerConflictWarning?,
    locationName: String,
    isResolvingLocation: Boolean,
    locationStatusMessage: String?,
    onToggleCircadian: (Boolean) -> Unit,
    onToggleSunTimers: (Boolean) -> Unit,
    onConfirmSolarTimers: () -> Unit,
    onDismissSolarTimerWarning: () -> Unit,
    onRequestCurrentLocation: () -> Unit,
    onSearchCity: (String, () -> Unit) -> Unit,
    onClearLocationStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showLocationDialog by remember { mutableStateOf(false) }
    val currentPhaseLabel = remember {
        CircadianSchedule.phaseLabelForHour(CircadianSchedule.currentHourOfDay())
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.WbTwilight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.circadian_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.circadian_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // (a) Auto Color Temp (Sun-Sync via WorkManager every 30 min)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.circadian_auto_ct_label),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${stringResource(R.string.circadian_auto_ct_desc)} • Now: $currentPhaseLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = circadianEnabled,
                        onCheckedChange = onToggleCircadian,
                        modifier = Modifier.testTag("circadian_auto_ct_switch")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // (b) Auto Sunset ON & Sunrise OFF (Hardware Timers 15 & 16)
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.circadian_sun_timers_label),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.circadian_sun_timers_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (isUpdatingSunTimers) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Switch(
                                checked = sunTimersEnabled,
                                onCheckedChange = onToggleSunTimers,
                                modifier = Modifier.testTag("circadian_sun_timers_switch")
                            )
                        }
                    }

                    // Resolved City Pill
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onClearLocationStatus()
                                showLocationDialog = true
                            }
                            .testTag("circadian_location_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = locationName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = stringResource(R.string.circadian_edit_location),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // Quick action buttons: Auto Current Location + City Search
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                onClearLocationStatus()
                                onRequestCurrentLocation()
                            },
                            enabled = !isResolvingLocation,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("circadian_use_current_location_button")
                        ) {
                            if (isResolvingLocation) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.MyLocation,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.circadian_use_current_location),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                onClearLocationStatus()
                                showLocationDialog = true
                            },
                            enabled = !isResolvingLocation,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("circadian_search_city_open_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "City",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLocationDialog) {
        CityLocationSearchDialog(
            currentLocationName = locationName,
            isResolving = isResolvingLocation,
            statusMessage = locationStatusMessage,
            onUseCurrentLocation = {
                onClearLocationStatus()
                onRequestCurrentLocation()
                showLocationDialog = false
            },
            onSearchCity = { query ->
                onSearchCity(query) {
                    showLocationDialog = false
                }
            },
            onDismiss = {
                onClearLocationStatus()
                showLocationDialog = false
            }
        )
    }

    if (pendingSolarTimerWarning != null) {
        SolarTimerWarningDialog(
            warning = pendingSolarTimerWarning,
            onConfirm = onConfirmSolarTimers,
            onDismiss = onDismissSolarTimerWarning
        )
    }
}

@Composable
private fun SolarTimerWarningDialog(
    warning: SolarTimerConflictWarning,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val details = buildString {
        if (warning.willEnableGlobalTimers && warning.unrelatedEnabledTimerIds.isNotEmpty()) {
            val ids = warning.unrelatedEnabledTimerIds.joinToString(", ") { "#$it" }
            append("Enabling Sunset/Sunrise turns on Tasmota's global timer engine, which will also activate existing enabled timer(s): $ids.")
        }
        if (warning.blinkActionTimerIds.isNotEmpty()) {
            if (isNotEmpty()) append("\n\n")
            val blinkIds = warning.blinkActionTimerIds.joinToString(", ") { "#$it" }
            append("Warning: Timer(s) $blinkIds use Action 3 (Blink/Rule), which can cause rapid bulb flickering if activated. Review them in the Timers tab first.")
        }
        if (warning.overwrittenSlotIds.isNotEmpty()) {
            if (isNotEmpty()) append("\n\n")
            val slots = warning.overwrittenSlotIds.joinToString(" and ") { "Timer #$it" }
            append("$slots already contains a custom schedule that will be replaced by Sunset ON / Sunrise OFF.")
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Existing Hardware Timers Found") },
        text = { Text(details) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("solar_warning_confirm_button")
            ) {
                Text("Enable Anyway")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("solar_warning_cancel_button")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun CityLocationSearchDialog(
    currentLocationName: String,
    isResolving: Boolean,
    statusMessage: String?,
    onUseCurrentLocation: () -> Unit,
    onSearchCity: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var cityQuery by remember { mutableStateOf("") }
    val canSearch = cityQuery.trim().length >= 2 && !isResolving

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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Solar Timer Location",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.action_dismiss)
                        )
                    }
                }

                Text(
                    text = "Current location: $currentLocationName. Use your phone's location or search any city/area so your bulb calculates Sunset & Sunrise locally.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FilledTonalButton(
                    onClick = onUseCurrentLocation,
                    enabled = !isResolving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("dialog_use_current_location_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.MyLocation,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.circadian_use_current_location))
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                OutlinedTextField(
                    value = cityQuery,
                    onValueChange = { cityQuery = it },
                    label = { Text(stringResource(R.string.circadian_city_search_label)) },
                    placeholder = { Text(stringResource(R.string.circadian_city_search_hint)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = null
                        )
                    },
                    singleLine = true,
                    enabled = !isResolving,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (canSearch) onSearchCity(cityQuery)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("location_city_search_input")
                )

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Button(
                    onClick = { if (canSearch) onSearchCity(cityQuery) },
                    enabled = canSearch,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("location_city_search_button")
                ) {
                    if (isResolving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Finding location…")
                    } else {
                        Text(stringResource(R.string.circadian_city_search_button))
                    }
                }
            }
        }
    }
}
