package com.example.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ambilight.AmbilightState
import com.example.ambilight.AmbilightStateHolder
import com.example.ambilight.ScreenAmbilightService
import com.example.audio.MusicSyncService
import com.example.audio.MusicSyncState
import com.example.audio.MusicSyncStateHolder
import com.example.dance.DancePartyState
import com.example.dance.DancePartyStateHolder
import com.example.dance.DancePartyVibe
import com.example.data.location.LocationResolver
import com.example.data.model.BulbState
import com.example.data.model.BulbStatePatch
import com.example.data.model.ConnectionStatus
import com.example.data.model.HardwareTimer
import com.example.data.model.LightMode
import com.example.data.model.LightingScene
import com.example.data.model.PowerCommand
import com.example.data.model.ScanProgress
import com.example.data.model.TasmotaPresets
import com.example.data.network.BulbCommandCoordinator
import com.example.data.network.ReconnectionSyncController
import com.example.data.network.SolarDisableOutcome
import com.example.data.network.SolarEnableOutcome
import com.example.data.network.SolarTimerConflictWarning
import com.example.data.network.SolarTimerManager
import com.example.data.network.SubnetScanner
import com.example.data.network.TasmotaApiClient
import com.example.data.network.WifiNetworkTracker
import com.example.data.prefs.BulbPreferences
import com.example.work.CircadianSchedule
import com.example.work.CircadianSyncExecutor
import com.example.work.CircadianSyncOutcome
import com.example.work.CircadianWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class TasmotaUiState(
    val bulbIp: String = BulbPreferences.DEFAULT_BULB_IP,
    val bulbState: BulbState = BulbState(),
    val connectionStatus: ConnectionStatus = ConnectionStatus.Idle,
    val statusBannerMessage: String? = null,
    val isBannerError: Boolean = false,
    val activeSceneId: String? = null,
    val circadianEnabled: Boolean = false,
    val sunTimersEnabled: Boolean = false,
    val isUpdatingSunTimers: Boolean = false,
    val pendingSolarTimerWarning: SolarTimerConflictWarning? = null,
    val locationName: String = BulbPreferences.DEFAULT_LOCATION_NAME,
    val latitude: String = BulbPreferences.DEFAULT_LATITUDE,
    val longitude: String = BulbPreferences.DEFAULT_LONGITUDE,
    val isResolvingLocation: Boolean = false,
    val locationStatusMessage: String? = null,
    val globalTimersEnabled: Boolean = false,
    val timers: List<HardwareTimer> = (1..16).map { HardwareTimer(id = it, time = "00:00", days = "0000000", action = 1) },
    val isLoadingTimers: Boolean = false,
    val savingTimerId: Int? = null,
    val scanProgress: ScanProgress = ScanProgress()
)

class TasmotaViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = BulbPreferences(application)
    private val wifiNetworkTracker = WifiNetworkTracker(application)
    private val apiClient = TasmotaApiClient()
    private val subnetScanner = SubnetScanner()
    private val syncController = ReconnectionSyncController()
    private val commandCoordinator = BulbCommandCoordinator.shared
    private val solarTimerManager = SolarTimerManager(
        apiClient = apiClient,
        didAppEnableGlobalTimers = preferences::didAppEnableGlobalTimers,
        setAppEnabledGlobalTimers = preferences::setAppEnabledGlobalTimers
    )

    private val _uiState = MutableStateFlow(
        TasmotaUiState(
            bulbIp = preferences.getBulbIp(),
            circadianEnabled = preferences.isCircadianEnabled(),
            sunTimersEnabled = preferences.isSunTimersEnabled(),
            locationName = preferences.getLocationName(),
            latitude = preferences.getLatitude(),
            longitude = preferences.getLongitude(),
            scanProgress = ScanProgress(
                subnetPrefix = subnetScanner.detectLocalSubnetPrefix(preferences.getBulbIp())
            )
        )
    )
    val uiState: StateFlow<TasmotaUiState> = _uiState.asStateFlow()
    val musicSyncState: StateFlow<MusicSyncState> = MusicSyncStateHolder.state
    val ambilightState: StateFlow<AmbilightState> = AmbilightStateHolder.state
    val dancePartyState: StateFlow<DancePartyState> = DancePartyStateHolder.state

    private var dancePartyJob: Job? = null
    private var sceneJob: Job? = null
    private var scanJob: Job? = null
    private var bannerAutoDismissJob: Job? = null

    init {
        wifiNetworkTracker.start()
        observeWifiTransitions()
        if (preferences.isCircadianEnabled()) {
            CircadianWorker.schedule(application, delayInitialRun = false)
        }
        syncBulbState(silent = true, withBackoff = true)
        observeMusicSyncState()
        observeAmbilightState()
        watchMusicSyncForDancePartyYield()
    }

    private fun observeWifiTransitions() {
        viewModelScope.launch {
            wifiNetworkTracker.state
                .drop(1) // Initial startup sync is already triggered in init
                .collect { linkState ->
                    if (!linkState.isConnected) {
                        // Wi-Fi dropped: cancel obsolete reconnect attempts and drop dead sockets
                        syncController.cancelActiveSync()
                        apiClient.resetForNetworkTransition()
                        return@collect
                    }

                    // Active Wi-Fi network appeared or LinkProperties gained an IPv4 route
                    apiClient.resetForNetworkTransition()
                    if (!DancePartyStateHolder.state.value.isActive) {
                        // Wait briefly if DHCP/LinkProperties IPv4 isn't ready yet; if IPv4 is ready, reconnect immediately
                        val settleDelayMs = if (linkState.isReadyForLocalLan) 0L else 350L
                        syncBulbState(
                            silent = true,
                            withBackoff = true,
                            initialDelayMs = settleDelayMs
                        )
                    }
                }
        }
    }

    /**
     * Called on Activity ON_RESUME: refreshes the active Wi-Fi Network snapshot,
     * rebuilds network-bound sockets, and runs a coordinated silent Status 11 sync
     * with bounded exponential backoff — NEVER sends modifying commands back to the bulb.
     */
    fun onAppResumed() {
        wifiNetworkTracker.refreshSnapshot(forceSocketReset = true)
        apiClient.resetForNetworkTransition()
        if (!DancePartyStateHolder.state.value.isActive) {
            syncBulbState(silent = true, withBackoff = true)
        }
    }

    private fun watchMusicSyncForDancePartyYield() {
        viewModelScope.launch {
            MusicSyncStateHolder.state.collect { sync ->
                if (sync.isActive && DancePartyStateHolder.state.value.isActive) {
                    stopDanceParty(restoreFade = false)
                }
            }
        }
    }

    private fun observeMusicSyncState() {
        viewModelScope.launch {
            MusicSyncStateHolder.state.collect { sync ->
                if (sync.isActive) {
                    _uiState.update { state ->
                        state.copy(
                            activeSceneId = null,
                            bulbState = state.bulbState.copy(
                                isPoweredOn = true,
                                mode = LightMode.RGB,
                                rgbHex = sync.lastBeatHex,
                                dimmer = sync.lastBeatDimmer,
                                scheme = 0
                            )
                        )
                    }
                }
                sync.statusError?.let { err ->
                    handleNetworkError(err)
                }
            }
        }
    }

    private fun observeAmbilightState() {
        viewModelScope.launch {
            AmbilightStateHolder.state.collect { ambi ->
                if (ambi.isActive) {
                    _uiState.update { state ->
                        state.copy(
                            activeSceneId = null,
                            bulbState = state.bulbState.copy(
                                isPoweredOn = true,
                                mode = LightMode.RGB,
                                rgbHex = ambi.lastHex,
                                scheme = 0
                            )
                        )
                    }
                }
                ambi.statusError?.let { err ->
                    handleNetworkError(err)
                }
            }
        }
    }

    private fun needsSchemeReset(): Boolean {
        val state = _uiState.value
        return state.bulbState.scheme != 0 || state.activeSceneId == "dance_party"
    }

    private fun stopLiveSyncServices() {
        if (MusicSyncStateHolder.state.value.isActive) {
            MusicSyncService.stop(getApplication())
        }
        if (AmbilightStateHolder.state.value.isActive) {
            ScreenAmbilightService.stop(getApplication())
        }
    }

    private fun stopDanceParty(restoreFade: Boolean = false) {
        val wasRunning = DancePartyStateHolder.state.value.isActive || dancePartyJob?.isActive == true
        dancePartyJob?.cancel()
        dancePartyJob = null
        DancePartyStateHolder.markStopped()
        _uiState.update { state ->
            state.copy(
                activeSceneId = if (state.activeSceneId == "dance_party") null else state.activeSceneId
            )
        }
        if (wasRunning && restoreFade) {
            val ip = _uiState.value.bulbIp
            viewModelScope.launch {
                apiClient.restoreSmoothTransitions(ip).onSuccess { latencyMs ->
                    _uiState.update {
                        it.copy(
                            connectionStatus = ConnectionStatus.Connected(latencyMs),
                            bulbState = it.bulbState.copy(fadeEnabled = true, speed = 5)
                        )
                    }
                }
            }
        }
    }

    fun syncBulbState(
        silent: Boolean = false,
        withBackoff: Boolean = !silent,
        initialDelayMs: Long = 0L
    ) {
        if (silent && DancePartyStateHolder.state.value.isActive) return
        val ip = _uiState.value.bulbIp
        if (!silent) {
            wifiNetworkTracker.refreshSnapshot(forceSocketReset = true)
            apiClient.resetForNetworkTransition()
        }
        syncController.launchSync(
            scope = viewModelScope,
            withExponentialBackoff = withBackoff,
            initialDelayMs = initialDelayMs,
            onStart = {
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.Syncing) }
            },
            executeAttempt = { attempt ->
                if (attempt > 0) {
                    wifiNetworkTracker.refreshSnapshot(forceSocketReset = true)
                    apiClient.resetForNetworkTransition()
                }
                apiClient.syncStatus(ip)
            },
            onSuccess = { (patch, latencyMs) ->
                applyPatch(patch, latencyMs)
                clearErrorBanner()
            },
            onFailure = { error ->
                val message = error.message ?: "Unable to connect to $ip"
                if (silent) {
                    _uiState.update { it.copy(connectionStatus = ConnectionStatus.Error(message)) }
                } else {
                    handleNetworkError(message)
                }
            }
        )
    }

    fun togglePower() {
        syncController.markUserStateMutation()
        stopDanceParty(restoreFade = false)
        stopLiveSyncServices()
        val ip = _uiState.value.bulbIp
        val targetOn = !_uiState.value.bulbState.isPoweredOn
        if (!targetOn) {
            CircadianWorker.activeStaticSceneOverride = false
        }
        val command = if (targetOn) PowerCommand.ON else PowerCommand.OFF
        _uiState.update {
            it.copy(
                bulbState = it.bulbState.copy(
                    isPoweredOn = targetOn,
                    fadeEnabled = true,
                    speed = 5
                ),
                activeSceneId = if (!targetOn) null else it.activeSceneId
            )
        }
        viewModelScope.launch {
            commandCoordinator.runUserCommand {
                apiClient.setPower(ip, command)
            }.fold(
                onSuccess = { (patch, latencyMs) ->
                    applyPatch(patch, latencyMs)
                    clearErrorBanner()
                },
                onFailure = { error ->
                    _uiState.update { it.copy(bulbState = it.bulbState.copy(isPoweredOn = !targetOn)) }
                    handleNetworkError(error.message ?: "Power command timed out")
                }
            )
        }
    }

    fun selectMode(mode: LightMode) {
        // Pure UI tab switch — never sends a command until user picks a color or temperature
        _uiState.update {
            it.copy(bulbState = it.bulbState.copy(mode = mode))
        }
    }

    /**
     * Updates local brightness readout smoothly during slider drag without sending HTTP requests.
     */
    fun onBrightnessChanged(value: Int) {
        val clamped = value.coerceIn(0, 100)
        _uiState.update {
            it.copy(
                bulbState = it.bulbState.copy(
                    dimmer = clamped,
                    isPoweredOn = if (clamped > 0) true else it.bulbState.isPoweredOn
                )
            )
        }
    }

    /**
     * Sends Dimmer command ONLY on explicit tap or slider release (onValueChangeFinished).
     */
    fun onBrightnessChangeFinished() {
        syncController.markUserStateMutation()
        stopDanceParty(restoreFade = false)
        stopLiveSyncServices()
        val finalDimmer = _uiState.value.bulbState.dimmer
        val resetScheme = needsSchemeReset()
        _uiState.update {
            it.copy(
                activeSceneId = null,
                bulbState = it.bulbState.copy(fadeEnabled = true, speed = 5)
            )
        }
        viewModelScope.launch {
            val ip = _uiState.value.bulbIp
            commandCoordinator.runUserCommand {
                apiClient.setDimmer(ip, finalDimmer, resetScheme = resetScheme, ensureSmoothFade = true)
            }.fold(
                onSuccess = { (patch, latencyMs) ->
                    applyPatch(patch, latencyMs)
                    clearErrorBanner()
                },
                onFailure = { error ->
                    handleNetworkError(error.message ?: "Brightness update timed out")
                }
            )
        }
    }

    /**
     * Updates local RGB preview during drag (immediate = false), or sends immediately on explicit swatch tap (immediate = true).
     */
    fun onColorHexSelected(hex6: String, immediate: Boolean = false) {
        val cleanHex = hex6.trim().removePrefix("#").uppercase().take(6)
        val shouldReset = needsSchemeReset()
        if (immediate) {
            syncController.markUserStateMutation()
            CircadianWorker.activeStaticSceneOverride = false
            stopDanceParty(restoreFade = false)
            stopLiveSyncServices()
        }
        _uiState.update {
            it.copy(
                bulbState = it.bulbState.copy(
                    rgbHex = cleanHex,
                    mode = LightMode.RGB,
                    isPoweredOn = true,
                    fadeEnabled = if (immediate) true else it.bulbState.fadeEnabled,
                    speed = if (immediate) 5 else it.bulbState.speed
                ),
                activeSceneId = if (immediate) null else it.activeSceneId
            )
        }
        if (immediate) {
            viewModelScope.launch {
                dispatchColor(cleanHex, shouldReset)
            }
        }
    }

    /**
     * Sends RGB Color command ONLY when user finishes tapping/dragging the color wheel.
     */
    fun onColorDragFinished() {
        syncController.markUserStateMutation()
        CircadianWorker.activeStaticSceneOverride = false
        stopDanceParty(restoreFade = false)
        stopLiveSyncServices()
        val finalHex = _uiState.value.bulbState.rgbHex
        val shouldReset = needsSchemeReset()
        _uiState.update {
            it.copy(
                activeSceneId = null,
                bulbState = it.bulbState.copy(fadeEnabled = true, speed = 5)
            )
        }
        viewModelScope.launch {
            dispatchColor(finalHex, shouldReset)
        }
    }

    private suspend fun dispatchColor(hex6: String, resetScheme: Boolean) {
        val ip = _uiState.value.bulbIp
        commandCoordinator.runUserCommand {
            apiClient.setColorHex(ip, hex6, resetScheme = resetScheme, ensureSmoothFade = true)
        }.fold(
            onSuccess = { (patch, latencyMs) ->
                applyPatch(patch, latencyMs)
                clearErrorBanner()
            },
            onFailure = { error ->
                handleNetworkError(error.message ?: "Color update timed out")
            }
        )
    }

    /**
     * Updates local CT preview during drag (immediate = false), or sends immediately on explicit preset tap (immediate = true).
     */
    fun onCtChanged(ct: Int, immediate: Boolean = false) {
        val clamped = ct.coerceIn(TasmotaPresets.CT_MIN_COOL, TasmotaPresets.CT_MAX_WARM)
        val shouldReset = needsSchemeReset()
        if (immediate) {
            syncController.markUserStateMutation()
            CircadianWorker.activeStaticSceneOverride = false
            stopDanceParty(restoreFade = false)
            stopLiveSyncServices()
        }
        _uiState.update {
            it.copy(
                bulbState = it.bulbState.copy(
                    ct = clamped,
                    mode = LightMode.WHITE,
                    isPoweredOn = true,
                    fadeEnabled = if (immediate) true else it.bulbState.fadeEnabled,
                    speed = if (immediate) 5 else it.bulbState.speed
                ),
                activeSceneId = if (immediate) null else it.activeSceneId
            )
        }
        if (immediate) {
            viewModelScope.launch {
                dispatchCt(clamped, shouldReset)
            }
        }
    }

    /**
     * Sends White CT command ONLY on explicit tap or slider release (onValueChangeFinished).
     */
    fun onCtChangeFinished() {
        syncController.markUserStateMutation()
        CircadianWorker.activeStaticSceneOverride = false
        stopDanceParty(restoreFade = false)
        stopLiveSyncServices()
        val finalCt = _uiState.value.bulbState.ct
        val shouldReset = needsSchemeReset()
        _uiState.update {
            it.copy(
                activeSceneId = null,
                bulbState = it.bulbState.copy(fadeEnabled = true, speed = 5)
            )
        }
        viewModelScope.launch {
            dispatchCt(finalCt, shouldReset)
        }
    }

    private suspend fun dispatchCt(ct: Int, resetScheme: Boolean) {
        val ip = _uiState.value.bulbIp
        commandCoordinator.runUserCommand {
            apiClient.setColorTemperature(ip, ct, resetScheme = resetScheme, ensureSmoothFade = true)
        }.fold(
            onSuccess = { (patch, latencyMs) ->
                applyPatch(patch, latencyMs)
                clearErrorBanner()
            },
            onFailure = { error ->
                handleNetworkError(error.message ?: "White temperature update timed out")
            }
        )
    }

    fun onFadeToggled(enabled: Boolean) {
        val currentSpeed = _uiState.value.bulbState.speed
        _uiState.update {
            it.copy(bulbState = it.bulbState.copy(fadeEnabled = enabled))
        }
        viewModelScope.launch {
            dispatchSmoothTransition(enabled, currentSpeed)
        }
    }

    fun onTransitionSpeedChanged(speed: Int) {
        val clamped = speed.coerceIn(1, 40)
        _uiState.update {
            it.copy(bulbState = it.bulbState.copy(fadeEnabled = true, speed = clamped))
        }
    }

    fun onTransitionSpeedFinished() {
        val state = _uiState.value.bulbState
        viewModelScope.launch {
            dispatchSmoothTransition(state.fadeEnabled, state.speed)
        }
    }

    private suspend fun dispatchSmoothTransition(fadeEnabled: Boolean, speed: Int) {
        val ip = _uiState.value.bulbIp
        apiClient.setSmoothTransitions(ip, fadeEnabled, speed).fold(
            onSuccess = { latencyMs ->
                _uiState.update {
                    it.copy(connectionStatus = ConnectionStatus.Connected(latencyMs))
                }
                clearErrorBanner()
            },
            onFailure = { error ->
                handleNetworkError(error.message ?: "Transition update timed out")
            }
        )
    }

    fun applyScene(scene: LightingScene) {
        if (scene.id == "dance_party") {
            toggleDanceParty()
            return
        }

        syncController.markUserStateMutation()
        CircadianWorker.activeStaticSceneOverride = true
        stopDanceParty(restoreFade = false)
        stopLiveSyncServices()
        val ip = _uiState.value.bulbIp
        sceneJob?.cancel()
        sceneJob = viewModelScope.launch {
            _uiState.update { it.copy(connectionStatus = ConnectionStatus.Syncing) }
            commandCoordinator.runUserCommand {
                apiClient.executeCommand(ip, scene.backlogCommand)
            }.fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            activeSceneId = scene.id,
                            bulbState = it.bulbState.copy(
                                scheme = scene.targetScheme,
                                fadeEnabled = true,
                                speed = 5
                            ),
                            connectionStatus = ConnectionStatus.Connected(res.latencyMs)
                        )
                    }
                    showInfoBanner("Applied scene: ${scene.name}")
                    delay(SCENE_SYNC_DELAY_MS)
                    if (!DancePartyStateHolder.state.value.isActive) {
                        syncBulbState(silent = true, withBackoff = false)
                    }
                },
                onFailure = { error ->
                    handleNetworkError(error.message ?: "Failed to apply scene: ${scene.name}")
                }
            )
        }
    }

    // --- App-Driven Millisecond Dance Party ---
    fun toggleDanceParty() {
        if (DancePartyStateHolder.state.value.isActive) {
            stopDanceParty(restoreFade = true)
            showInfoBanner("Dance Party stopped")
            return
        }
        startDanceParty(DancePartyStateHolder.state.value.activeVibe)
    }

    fun selectDancePartyVibe(vibe: DancePartyVibe) {
        DancePartyStateHolder.selectVibe(vibe)
        if (!DancePartyStateHolder.state.value.isActive) {
            startDanceParty(vibe)
        } else {
            showInfoBanner("Dance Party • ${vibe.displayName} (${vibe.intervalMs}ms)")
        }
    }

    private fun startDanceParty(initialVibe: DancePartyVibe) {
        sceneJob?.cancel()
        stopLiveSyncServices()
        dancePartyJob?.cancel()

        val ip = _uiState.value.bulbIp
        val firstFrame = initialVibe.frameAt(0)

        // Immediately mark Dance Party active in the UI so Status 11 never deselects or flashes white
        DancePartyStateHolder.markStarted(initialVibe)
        _uiState.update { state ->
            state.copy(
                activeSceneId = "dance_party",
                bulbState = state.bulbState.copy(
                    isPoweredOn = true,
                    mode = LightMode.RGB,
                    rgbHex = firstFrame.colorHex,
                    dimmer = firstFrame.dimmer,
                    fadeEnabled = false,
                    speed = 1,
                    scheme = 0
                )
            )
        }

        dancePartyJob = viewModelScope.launch {
            val initResult = apiClient.initDancePartyMode(ip)
            if (initResult.isFailure) {
                stopDanceParty(restoreFade = false)
                handleNetworkError(initResult.exceptionOrNull()?.message ?: "Failed to start Dance Party")
                return@launch
            }

            clearErrorBanner()
            _uiState.update {
                it.copy(connectionStatus = ConnectionStatus.Connected(initResult.getOrDefault(1L)))
            }
            showInfoBanner("Dance Party • ${initialVibe.displayName}")

            var step = 0
            var currentVibe = DancePartyStateHolder.state.value.activeVibe
            var consecutiveFailures = 0

            while (isActive && DancePartyStateHolder.state.value.isActive) {
                val activeVibe = DancePartyStateHolder.state.value.activeVibe
                if (activeVibe != currentVibe) {
                    currentVibe = activeVibe
                    step = 0
                }
                val frame = currentVibe.frameAt(step++)
                DancePartyStateHolder.updateFrame(frame)
                _uiState.update { state ->
                    if (!DancePartyStateHolder.state.value.isActive) state
                    else state.copy(
                        activeSceneId = "dance_party",
                        bulbState = state.bulbState.copy(
                            isPoweredOn = true,
                            mode = LightMode.RGB,
                            rgbHex = frame.colorHex,
                            dimmer = frame.dimmer,
                            fadeEnabled = false,
                            speed = 1,
                            scheme = 0
                        )
                    )
                }

                val startMs = SystemClock.elapsedRealtime()
                val frameResult = apiClient.sendDancePartyFrame(ip, frame.colorHex, frame.dimmer)
                if (frameResult.isSuccess) {
                    consecutiveFailures = 0
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures >= MAX_DANCE_FAILURES) {
                        stopDanceParty(restoreFade = false)
                        handleNetworkError(
                            frameResult.exceptionOrNull()?.message ?: "Lost connection during Dance Party"
                        )
                        return@launch
                    }
                }

                val elapsedMs = SystemClock.elapsedRealtime() - startMs
                val sleepMs = (currentVibe.intervalMs - elapsedMs).coerceAtLeast(MIN_DANCE_BREATHER_MS)
                delay(sleepMs)
            }
        }
    }

    // --- Music Sync ---
    fun startMicrophoneSync() {
        if (AmbilightStateHolder.state.value.isActive) {
            ScreenAmbilightService.stop(getApplication())
        }
        val ip = _uiState.value.bulbIp
        clearErrorBanner()
        MusicSyncService.startMicrophone(getApplication(), ip)
        showInfoBanner("Bass Music Sync started (Microphone)")
    }

    fun startPhoneAudioSync(resultCode: Int, resultData: Intent) {
        if (AmbilightStateHolder.state.value.isActive) {
            ScreenAmbilightService.stop(getApplication())
        }
        val ip = _uiState.value.bulbIp
        clearErrorBanner()
        MusicSyncService.startPhoneAudio(getApplication(), ip, resultCode, resultData)
        showInfoBanner("Bass Music Sync started (Phone Audio)")
    }

    fun stopMusicSync() {
        MusicSyncService.stop(getApplication())
        showInfoBanner("Music Sync stopped")
    }

    fun onMusicSyncSensitivityChanged(sensitivity: Float) {
        MusicSyncStateHolder.setSensitivity(sensitivity)
    }

    fun reportMusicSyncError(message: String) {
        handleNetworkError(message)
    }

    // --- Screen Ambilight ---
    fun startAmbilight(resultCode: Int, resultData: Intent) {
        stopDanceParty(restoreFade = false)
        if (MusicSyncStateHolder.state.value.isActive) {
            MusicSyncService.stop(getApplication())
        }
        val ip = _uiState.value.bulbIp
        clearErrorBanner()
        ScreenAmbilightService.start(getApplication(), ip, resultCode, resultData)
        _uiState.update {
            it.copy(bulbState = it.bulbState.copy(fadeEnabled = false, speed = 1))
        }
        showInfoBanner("Screen Ambilight started")
    }

    fun stopAmbilight() {
        ScreenAmbilightService.stop(getApplication())
        val ip = _uiState.value.bulbIp
        viewModelScope.launch {
            apiClient.restoreSmoothTransitions(ip).onSuccess {
                _uiState.update {
                    it.copy(bulbState = it.bulbState.copy(fadeEnabled = true, speed = 5))
                }
            }
        }
        showInfoBanner("Screen Ambilight stopped")
    }

    // --- Circadian Rhythm & Sunset/Sunrise Hardware Timers ---
    fun toggleCircadian(enabled: Boolean) {
        preferences.setCircadianEnabled(enabled)
        _uiState.update { it.copy(circadianEnabled = enabled) }
        if (enabled) {
            CircadianWorker.activeStaticSceneOverride = false
            // Schedule with 30-min initial delay so WorkManager never duplicates our immediate sync below
            CircadianWorker.schedule(getApplication(), delayInitialRun = true)
            val phaseLabel = CircadianSchedule.phaseLabelForHour(CircadianSchedule.currentHourOfDay())
            showInfoBanner("Circadian Sun-Sync active ($phaseLabel)")

            val ip = _uiState.value.bulbIp
            viewModelScope.launch {
                val outcome = CircadianSyncExecutor.execute(
                    coordinator = commandCoordinator,
                    isCircadianEnabled = { preferences.isCircadianEnabled() },
                    isDynamicModeActive = {
                        DancePartyStateHolder.state.value.isActive ||
                            AmbilightStateHolder.state.value.isActive ||
                            MusicSyncStateHolder.state.value.isActive
                    },
                    hasActiveManualSceneOverride = { CircadianWorker.activeStaticSceneOverride },
                    hourOfDay = CircadianSchedule.currentHourOfDay(),
                    fetchStatus = { apiClient.syncStatus(ip).map { it.first } },
                    sendCtCommand = { cmd -> apiClient.executeCommand(ip, cmd).map { Unit } }
                )
                if (outcome is CircadianSyncOutcome.Applied) {
                    delay(SCENE_SYNC_DELAY_MS)
                    syncBulbState(silent = true, withBackoff = false)
                }
            }
        } else {
            CircadianWorker.cancel(getApplication())
            showInfoBanner("Circadian Sun-Sync paused")
        }
    }

    fun toggleSunTimers(enabled: Boolean, confirmedByUser: Boolean = false) {
        syncController.markUserStateMutation()
        val ip = _uiState.value.bulbIp
        val lat = _uiState.value.latitude
        val lon = _uiState.value.longitude
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUpdatingSunTimers = true,
                    pendingSolarTimerWarning = if (confirmedByUser || !enabled) null else it.pendingSolarTimerWarning
                )
            }

            if (enabled) {
                val outcome = commandCoordinator.runUserCommand {
                    solarTimerManager.enableSolarTimers(
                        ip = ip,
                        latitude = lat,
                        longitude = lon,
                        confirmedByUser = confirmedByUser
                    )
                }
                when (outcome) {
                    is SolarEnableOutcome.ConfirmationRequired -> {
                        _uiState.update {
                            it.copy(
                                isUpdatingSunTimers = false,
                                pendingSolarTimerWarning = outcome.warning
                            )
                        }
                    }

                    is SolarEnableOutcome.Success -> {
                        preferences.setSunTimersEnabled(true)
                        _uiState.update {
                            it.copy(
                                sunTimersEnabled = true,
                                isUpdatingSunTimers = false,
                                pendingSolarTimerWarning = null,
                                connectionStatus = ConnectionStatus.Connected(outcome.latencyMs)
                            )
                        }
                        val banner = outcome.clockAdvisory
                            ?: "Verified Sunset ON (T15) & Sunrise OFF (T16) for ${_uiState.value.locationName}"
                        showInfoBanner(banner)
                    }

                    is SolarEnableOutcome.Failure -> {
                        _uiState.update {
                            it.copy(
                                isUpdatingSunTimers = false,
                                pendingSolarTimerWarning = null
                            )
                        }
                        handleNetworkError(outcome.message)
                    }
                }
            } else {
                val outcome = commandCoordinator.runUserCommand {
                    solarTimerManager.disableSolarTimers(ip)
                }
                when (outcome) {
                    is SolarDisableOutcome.Success -> {
                        preferences.setSunTimersEnabled(false)
                        _uiState.update {
                            it.copy(
                                sunTimersEnabled = false,
                                isUpdatingSunTimers = false,
                                pendingSolarTimerWarning = null,
                                connectionStatus = ConnectionStatus.Connected(outcome.latencyMs)
                            )
                        }
                        val msg = if (outcome.globalTimersRestoredOff) {
                            "Sunset/Sunrise timers disabled & global timers restored OFF"
                        } else {
                            "Sunset/Sunrise timers (T15 & T16) disabled (other timers preserved)"
                        }
                        showInfoBanner(msg)
                    }

                    is SolarDisableOutcome.Failure -> {
                        _uiState.update { it.copy(isUpdatingSunTimers = false) }
                        handleNetworkError(outcome.message)
                    }
                }
            }
        }
    }

    fun confirmPendingSolarTimers() {
        toggleSunTimers(enabled = true, confirmedByUser = true)
    }

    fun dismissPendingSolarTimerWarning() {
        _uiState.update { it.copy(pendingSolarTimerWarning = null) }
    }

    fun useCurrentLocation(onResolved: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(isResolvingLocation = true, locationStatusMessage = null) }
            LocationResolver.fetchCurrentLocation(getApplication()).fold(
                onSuccess = { resolved ->
                    applyResolvedLocation(
                        displayName = resolved.displayName,
                        latitude = resolved.latitude,
                        longitude = resolved.longitude,
                        onResolved = onResolved
                    )
                },
                onFailure = { error ->
                    val msg = error.message ?: "Could not detect current location."
                    _uiState.update { it.copy(isResolvingLocation = false, locationStatusMessage = msg) }
                    handleNetworkError(msg)
                }
            )
        }
    }

    fun searchAndApplyCity(cityQuery: String, onResolved: () -> Unit = {}) {
        viewModelScope.launch {
            _uiState.update { it.copy(isResolvingLocation = true, locationStatusMessage = null) }
            LocationResolver.searchCityOrArea(getApplication(), cityQuery).fold(
                onSuccess = { resolved ->
                    applyResolvedLocation(
                        displayName = resolved.displayName,
                        latitude = resolved.latitude,
                        longitude = resolved.longitude,
                        onResolved = onResolved
                    )
                },
                onFailure = { error ->
                    val msg = error.message ?: "City lookup failed."
                    _uiState.update { it.copy(isResolvingLocation = false, locationStatusMessage = msg) }
                }
            )
        }
    }

    fun reportLocationError(message: String) {
        _uiState.update { it.copy(isResolvingLocation = false, locationStatusMessage = message) }
        handleNetworkError(message)
    }

    fun clearLocationStatusMessage() {
        _uiState.update { it.copy(locationStatusMessage = null) }
    }

    private suspend fun applyResolvedLocation(
        displayName: String,
        latitude: String,
        longitude: String,
        onResolved: () -> Unit
    ) {
        preferences.saveLocation(displayName, latitude, longitude)
        _uiState.update {
            it.copy(
                locationName = displayName,
                latitude = latitude,
                longitude = longitude
            )
        }
        val ip = _uiState.value.bulbIp
        apiClient.configureSunLocation(ip, latitude, longitude).fold(
            onSuccess = { latencyMs ->
                _uiState.update {
                    it.copy(
                        isResolvingLocation = false,
                        locationStatusMessage = null,
                        connectionStatus = ConnectionStatus.Connected(latencyMs)
                    )
                }
                showInfoBanner("Solar location set to $displayName")
                onResolved()
            },
            onFailure = { error ->
                val msg = error.message ?: "Saved $displayName locally, but bulb was unreachable"
                _uiState.update { it.copy(isResolvingLocation = false, locationStatusMessage = msg) }
                handleNetworkError(msg)
            }
        )
    }

    // --- Hardware Timers Screen ---
    fun fetchTimers() {
        val ip = _uiState.value.bulbIp
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingTimers = true) }
            apiClient.fetchTimers(ip).fold(
                onSuccess = { payload ->
                    _uiState.update {
                        it.copy(
                            globalTimersEnabled = payload.globalEnabled,
                            timers = payload.timers,
                            isLoadingTimers = false
                        )
                    }
                    clearErrorBanner()
                },
                onFailure = { error ->
                    _uiState.update { it.copy(isLoadingTimers = false) }
                    handleNetworkError(error.message ?: "Failed to load hardware timers")
                }
            )
        }
    }

    fun toggleGlobalTimers(enabled: Boolean) {
        val ip = _uiState.value.bulbIp
        // User explicitly took ownership of global timers state; do not auto-revert on Sunset/Sunrise disable
        preferences.setAppEnabledGlobalTimers(false)
        _uiState.update { it.copy(globalTimersEnabled = enabled) }
        viewModelScope.launch {
            commandCoordinator.runUserCommand {
                apiClient.setGlobalTimersEnabled(ip, enabled)
            }.fold(
                onSuccess = { confirmed ->
                    _uiState.update { it.copy(globalTimersEnabled = confirmed) }
                    showInfoBanner(if (confirmed) "Hardware timers enabled" else "Hardware timers paused")
                },
                onFailure = { error ->
                    _uiState.update { it.copy(globalTimersEnabled = !enabled) }
                    handleNetworkError(error.message ?: "Could not update master timers switch")
                }
            )
        }
    }

    fun saveTimer(timer: HardwareTimer) {
        val ip = _uiState.value.bulbIp
        viewModelScope.launch {
            _uiState.update { it.copy(savingTimerId = timer.id) }
            apiClient.saveTimer(ip, timer).fold(
                onSuccess = { saved ->
                    _uiState.update { state ->
                        val updatedList = state.timers.map { if (it.id == saved.id) saved else it }
                        state.copy(
                            timers = updatedList,
                            savingTimerId = null
                        )
                    }
                    showInfoBanner("Saved Timer ${saved.id} (${saved.time})")
                },
                onFailure = { error ->
                    _uiState.update { it.copy(savingTimerId = null) }
                    handleNetworkError(error.message ?: "Could not save Timer ${timer.id}")
                }
            )
        }
    }

    fun updateBulbIp(newIp: String) {
        val cleanIp = TasmotaApiClient.sanitizeHost(newIp)
        if (!BulbPreferences.isValidHostOrIp(cleanIp)) return
        stopSubnetScan()
        apiClient.evictStaleConnections()
        preferences.saveBulbIp(cleanIp)
        _uiState.update {
            it.copy(
                bulbIp = cleanIp,
                scanProgress = it.scanProgress.copy(
                    subnetPrefix = subnetScanner.detectLocalSubnetPrefix(cleanIp)
                )
            )
        }
        syncBulbState(silent = false)
        fetchTimers()
    }

    fun startSubnetScan() {
        scanJob?.cancel()
        val detectedPrefix = subnetScanner.detectLocalSubnetPrefix(_uiState.value.bulbIp)
        scanJob = viewModelScope.launch {
            subnetScanner.scanSubnet(detectedPrefix)
                .catch { error ->
                    _uiState.update {
                        it.copy(
                            scanProgress = it.scanProgress.copy(
                                isScanning = false,
                                hasCompleted = true,
                                errorMessage = error.message ?: "Subnet scan failed"
                            )
                        )
                    }
                }
                .collect { progress ->
                    _uiState.update { it.copy(scanProgress = progress) }
                }
        }
    }

    fun stopSubnetScan() {
        scanJob?.cancel()
        scanJob = null
        _uiState.update {
            it.copy(
                scanProgress = it.scanProgress.copy(isScanning = false)
            )
        }
    }

    fun dismissBanner() {
        bannerAutoDismissJob?.cancel()
        _uiState.update { it.copy(statusBannerMessage = null, isBannerError = false) }
    }

    /**
     * Pure read-only UI sync from Status 11 or command responses. NEVER sends any command back.
     */
    private fun applyPatch(patch: BulbStatePatch, latencyMs: Long) {
        val danceRunning = DancePartyStateHolder.state.value.isActive
        _uiState.update { state ->
            val current = state.bulbState
            val resolvedScheme = patch.scheme ?: current.scheme
            val resolvedSceneId = when {
                danceRunning -> "dance_party"
                else -> state.activeSceneId
            }
            state.copy(
                connectionStatus = ConnectionStatus.Connected(latencyMs),
                activeSceneId = resolvedSceneId,
                bulbState = if (danceRunning) {
                    current.copy(
                        wifiSsid = patch.wifiSsid ?: current.wifiSsid,
                        wifiRssi = patch.wifiRssi ?: current.wifiRssi,
                        lastSyncedEpochMs = System.currentTimeMillis()
                    )
                } else {
                    current.copy(
                        isPoweredOn = patch.isPoweredOn ?: current.isPoweredOn,
                        dimmer = patch.dimmer ?: current.dimmer,
                        rgbHex = patch.rgbHex ?: current.rgbHex,
                        ct = patch.ct ?: current.ct,
                        mode = patch.mode ?: current.mode,
                        fadeEnabled = patch.fadeEnabled ?: current.fadeEnabled,
                        speed = patch.speed ?: current.speed,
                        scheme = resolvedScheme,
                        wifiSsid = patch.wifiSsid ?: current.wifiSsid,
                        wifiRssi = patch.wifiRssi ?: current.wifiRssi,
                        lastSyncedEpochMs = System.currentTimeMillis()
                    )
                }
            )
        }
    }

    private fun handleNetworkError(message: String) {
        bannerAutoDismissJob?.cancel()
        _uiState.update {
            it.copy(
                connectionStatus = ConnectionStatus.Error(message),
                statusBannerMessage = message,
                isBannerError = true
            )
        }
    }

    private fun showInfoBanner(message: String) {
        bannerAutoDismissJob?.cancel()
        _uiState.update {
            it.copy(statusBannerMessage = message, isBannerError = false)
        }
        bannerAutoDismissJob = viewModelScope.launch {
            delay(2800L)
            _uiState.update {
                if (!it.isBannerError && it.statusBannerMessage == message) {
                    it.copy(statusBannerMessage = null)
                } else it
            }
        }
    }

    private fun clearErrorBanner() {
        _uiState.update {
            if (it.isBannerError) it.copy(statusBannerMessage = null, isBannerError = false) else it
        }
    }

    override fun onCleared() {
        super.onCleared()
        syncController.cancelActiveSync()
        dancePartyJob?.cancel()
        DancePartyStateHolder.markStopped()
        scanJob?.cancel()
        wifiNetworkTracker.stop()
    }

    companion object {
        private const val SCENE_SYNC_DELAY_MS = 500L
        private const val MIN_DANCE_BREATHER_MS = 35L
        private const val MAX_DANCE_FAILURES = 5
    }
}
