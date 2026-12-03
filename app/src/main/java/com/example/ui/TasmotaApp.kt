package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.audio.AudioSyncSource
import com.example.data.model.ConnectionStatus
import com.example.ui.components.AudioSourceDialog
import com.example.ui.components.SettingsDiscoveryDialog
import com.example.ui.screens.ControlScreen
import com.example.ui.screens.TimersScreen
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusCoral
import com.example.ui.theme.StatusEmerald
import com.example.ui.theme.StatusWarning
import com.example.ui.viewmodel.TasmotaUiState
import com.example.ui.viewmodel.TasmotaViewModel

private enum class AppDestination {
    CONTROL,
    TIMERS
}

@Composable
fun TasmotaApp(
    viewModel: TasmotaViewModel
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val dancePartyState by viewModel.dancePartyState.collectAsStateWithLifecycle()
    val musicSyncState by viewModel.musicSyncState.collectAsStateWithLifecycle()
    val ambilightState by viewModel.ambilightState.collectAsStateWithLifecycle()
    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.CONTROL) }
    var showSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showAudioSourceDialog by rememberSaveable { mutableStateOf(false) }
    var pendingAudioSource by rememberSaveable { mutableStateOf<AudioSyncSource?>(null) }
    var pendingAmbilightStart by rememberSaveable { mutableStateOf(false) }

    // Silently evict stale OkHttp sockets and sync Status 11 whenever returning to the app
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onAppResumed()
    }

    // Coarse Location runtime permission launcher for Circadian Auto Location
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.useCurrentLocation()
        } else {
            viewModel.reportLocationError(
                "Location permission denied. Use City or Area search instead."
            )
        }
    }

    fun requestCurrentLocation() {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.useCurrentLocation()
        } else {
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    // Per-session MediaProjection consent launcher for Phone Audio Music Sync
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.startPhoneAudioSync(result.resultCode, data)
        } else {
            viewModel.reportMusicSyncError("Phone Audio capture cancelled — MediaProjection consent is required.")
        }
    }

    // Per-session MediaProjection consent launcher for Screen Ambilight
    val ambilightProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.startAmbilight(result.resultCode, data)
        } else {
            viewModel.reportMusicSyncError("Screen Ambilight cancelled — screen capture consent is required.")
        }
    }

    val launchMediaProjectionConsent: (Boolean) -> Unit = { forAmbilight ->
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (manager != null) {
            if (forAmbilight) {
                ambilightProjectionLauncher.launch(manager.createScreenCaptureIntent())
            } else {
                mediaProjectionLauncher.launch(manager.createScreenCaptureIntent())
            }
        } else {
            viewModel.reportMusicSyncError("MediaProjection service is unavailable on this device.")
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (pendingAmbilightStart) {
            pendingAmbilightStart = false
            launchMediaProjectionConsent(true)
            return@rememberLauncherForActivityResult
        }

        val recordGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val source = pendingAudioSource
        pendingAudioSource = null
        if (!recordGranted) {
            viewModel.reportMusicSyncError("Audio permission is required for Music Sync.")
        } else {
            when (source) {
                AudioSyncSource.PHONE_AUDIO -> launchMediaProjectionConsent(false)
                AudioSyncSource.MICROPHONE -> viewModel.startMicrophoneSync()
                null -> Unit
            }
        }
    }

    fun requestAudioSourceStart(source: AudioSyncSource) {
        val requiredPermissions = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (requiredPermissions.isNotEmpty()) {
            pendingAudioSource = source
            permissionsLauncher.launch(requiredPermissions.toTypedArray())
        } else {
            when (source) {
                AudioSyncSource.PHONE_AUDIO -> launchMediaProjectionConsent(false)
                AudioSyncSource.MICROPHONE -> viewModel.startMicrophoneSync()
            }
        }
    }

    fun requestAmbilightStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingAmbilightStart = true
            permissionsLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        } else {
            launchMediaProjectionConsent(true)
        }
    }

    BackHandler(enabled = currentDestination != AppDestination.CONTROL) {
        currentDestination = AppDestination.CONTROL
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 700.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TasmotaTopBar(
                    bulbIp = uiState.bulbIp,
                    connectionStatus = uiState.connectionStatus,
                    onRefresh = {
                        viewModel.syncBulbState()
                        if (currentDestination == AppDestination.TIMERS) {
                            viewModel.fetchTimers()
                        }
                    },
                    onOpenSettings = { showSettingsDialog = true }
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 0.dp
                    ) {
                        NavigationBarItem(
                            selected = currentDestination == AppDestination.CONTROL,
                            onClick = { currentDestination = AppDestination.CONTROL },
                            icon = {
                                Icon(
                                    imageVector = if (currentDestination == AppDestination.CONTROL) {
                                        Icons.Filled.Lightbulb
                                    } else {
                                        Icons.Outlined.Lightbulb
                                    },
                                    contentDescription = stringResource(R.string.nav_control)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_control)) },
                            modifier = Modifier.testTag("nav_control")
                        )
                        NavigationBarItem(
                            selected = currentDestination == AppDestination.TIMERS,
                            onClick = { currentDestination = AppDestination.TIMERS },
                            icon = {
                                Icon(
                                    imageVector = if (currentDestination == AppDestination.TIMERS) {
                                        Icons.Filled.Schedule
                                    } else {
                                        Icons.Outlined.Schedule
                                    },
                                    contentDescription = stringResource(R.string.nav_timers)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_timers)) },
                            modifier = Modifier.testTag("nav_timers")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        NavigationRailItem(
                            selected = currentDestination == AppDestination.CONTROL,
                            onClick = { currentDestination = AppDestination.CONTROL },
                            icon = {
                                Icon(
                                    imageVector = if (currentDestination == AppDestination.CONTROL) {
                                        Icons.Filled.Lightbulb
                                    } else {
                                        Icons.Outlined.Lightbulb
                                    },
                                    contentDescription = stringResource(R.string.nav_control)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_control)) },
                            modifier = Modifier.testTag("rail_control")
                        )
                        NavigationRailItem(
                            selected = currentDestination == AppDestination.TIMERS,
                            onClick = { currentDestination = AppDestination.TIMERS },
                            icon = {
                                Icon(
                                    imageVector = if (currentDestination == AppDestination.TIMERS) {
                                        Icons.Filled.Schedule
                                    } else {
                                        Icons.Outlined.Schedule
                                    },
                                    contentDescription = stringResource(R.string.nav_timers)
                                )
                            },
                            label = { Text(stringResource(R.string.nav_timers)) },
                            modifier = Modifier.testTag("rail_timers")
                        )
                    }
                }

                Column(modifier = Modifier.fillMaxSize()) {
                    NonBlockingStatusBanner(
                        uiState = uiState,
                        onDismiss = viewModel::dismissBanner
                    )

                    when (currentDestination) {
                        AppDestination.CONTROL -> {
                            ControlScreen(
                                bulbState = uiState.bulbState,
                                activeSceneId = uiState.activeSceneId,
                                dancePartyState = dancePartyState,
                                musicSyncState = musicSyncState,
                                ambilightState = ambilightState,
                                circadianEnabled = uiState.circadianEnabled,
                                sunTimersEnabled = uiState.sunTimersEnabled,
                                isUpdatingSunTimers = uiState.isUpdatingSunTimers,
                                pendingSolarTimerWarning = uiState.pendingSolarTimerWarning,
                                locationName = uiState.locationName,
                                isResolvingLocation = uiState.isResolvingLocation,
                                locationStatusMessage = uiState.locationStatusMessage,
                                onTogglePower = viewModel::togglePower,
                                onSelectMode = viewModel::selectMode,
                                onBrightnessChanged = viewModel::onBrightnessChanged,
                                onBrightnessFinished = viewModel::onBrightnessChangeFinished,
                                onColorHexSelected = viewModel::onColorHexSelected,
                                onColorDragFinished = viewModel::onColorDragFinished,
                                onCtChanged = viewModel::onCtChanged,
                                onCtFinished = viewModel::onCtChangeFinished,
                                onFadeToggled = viewModel::onFadeToggled,
                                onTransitionSpeedChanged = viewModel::onTransitionSpeedChanged,
                                onTransitionSpeedFinished = viewModel::onTransitionSpeedFinished,
                                onApplyScene = viewModel::applyScene,
                                onSelectDanceVibe = viewModel::selectDancePartyVibe,
                                onStopDanceParty = viewModel::toggleDanceParty,
                                onRequestStartMusicSync = { showAudioSourceDialog = true },
                                onStopMusicSync = viewModel::stopMusicSync,
                                onMusicSyncSensitivityChanged = viewModel::onMusicSyncSensitivityChanged,
                                onRequestStartAmbilight = ::requestAmbilightStart,
                                onStopAmbilight = viewModel::stopAmbilight,
                                onToggleCircadian = viewModel::toggleCircadian,
                                onToggleSunTimers = { enabled -> viewModel.toggleSunTimers(enabled) },
                                onConfirmSolarTimers = viewModel::confirmPendingSolarTimers,
                                onDismissSolarTimerWarning = viewModel::dismissPendingSolarTimerWarning,
                                onRequestCurrentLocation = ::requestCurrentLocation,
                                onSearchCity = viewModel::searchAndApplyCity,
                                onClearLocationStatus = viewModel::clearLocationStatusMessage,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        AppDestination.TIMERS -> {
                            TimersScreen(
                                globalTimersEnabled = uiState.globalTimersEnabled,
                                timers = uiState.timers,
                                isLoading = uiState.isLoadingTimers,
                                savingTimerId = uiState.savingTimerId,
                                onFetchTimers = viewModel::fetchTimers,
                                onToggleGlobalTimers = viewModel::toggleGlobalTimers,
                                onSaveTimer = viewModel::saveTimer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettingsDialog) {
        SettingsDiscoveryDialog(
            currentIp = uiState.bulbIp,
            scanProgress = uiState.scanProgress,
            onSaveIp = viewModel::updateBulbIp,
            onStartScan = viewModel::startSubnetScan,
            onStopScan = viewModel::stopSubnetScan,
            onDismiss = { showSettingsDialog = false }
        )
    }

    if (showAudioSourceDialog) {
        AudioSourceDialog(
            onSelectSource = { source ->
                showAudioSourceDialog = false
                requestAudioSourceStart(source)
            },
            onDismiss = { showAudioSourceDialog = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TasmotaTopBar(
    bulbIp: String,
    connectionStatus: ConnectionStatus,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val dotColor: Color
    val statusText: String
    when (connectionStatus) {
        ConnectionStatus.Idle -> {
            dotColor = MaterialTheme.colorScheme.onSurfaceVariant
            statusText = stringResource(R.string.status_idle)
        }
        ConnectionStatus.Syncing -> {
            dotColor = StatusWarning
            statusText = stringResource(R.string.status_syncing)
        }
        is ConnectionStatus.Connected -> {
            dotColor = StatusEmerald
            statusText = "${stringResource(R.string.status_connected)} • ${connectionStatus.latencyMs}ms"
        }
        is ConnectionStatus.Error -> {
            dotColor = StatusCoral
            statusText = stringResource(R.string.status_offline)
        }
    }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground
        ),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenSettings)
                        .testTag("top_ip_chip")
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = "$bulbIp • $statusText",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        actions = {
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.testTag("refresh_button")
            ) {
                if (connectionStatus == ConnectionStatus.Syncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.action_refresh)
                    )
                }
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("settings_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = stringResource(R.string.action_settings)
                )
            }
        }
    )
}

@Composable
private fun NonBlockingStatusBanner(
    uiState: TasmotaUiState,
    onDismiss: () -> Unit
) {
    val message = uiState.statusBannerMessage
    AnimatedVisibility(
        visible = !message.isNullOrBlank(),
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically()
    ) {
        if (!message.isNullOrBlank()) {
            val containerColor = if (uiState.isBannerError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            }
            val contentColor = if (uiState.isBannerError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = containerColor,
                border = BorderStroke(
                    width = 1.dp,
                    color = contentColor.copy(alpha = 0.25f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("status_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (uiState.isBannerError) Icons.Filled.CloudOff else Icons.Filled.Info,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("banner_dismiss_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.action_dismiss),
                            tint = contentColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
