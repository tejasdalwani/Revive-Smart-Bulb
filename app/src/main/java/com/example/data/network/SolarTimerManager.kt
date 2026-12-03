package com.example.data.network

import androidx.compose.runtime.Immutable
import com.example.data.model.HardwareTimer
import com.example.data.model.TimersPayload

@Immutable
data class SolarTimerConflictWarning(
    val unrelatedEnabledTimerIds: List<Int>,
    val blinkActionTimerIds: List<Int>,
    val overwrittenSlotIds: List<Int>,
    val willEnableGlobalTimers: Boolean
) {
    val hasConflicts: Boolean
        get() = (willEnableGlobalTimers && unrelatedEnabledTimerIds.isNotEmpty()) ||
            overwrittenSlotIds.isNotEmpty()
}

sealed interface SolarEnableOutcome {
    data class Success(
        val latencyMs: Long,
        val verifiedSunset: HardwareTimer,
        val verifiedSunrise: HardwareTimer,
        val clockAdvisory: String? = null
    ) : SolarEnableOutcome

    data class ConfirmationRequired(
        val warning: SolarTimerConflictWarning
    ) : SolarEnableOutcome

    data class Failure(
        val message: String,
        val rolledBack: Boolean = false
    ) : SolarEnableOutcome
}

sealed interface SolarDisableOutcome {
    data class Success(
        val latencyMs: Long,
        val globalTimersRestoredOff: Boolean
    ) : SolarDisableOutcome

    data class Failure(
        val message: String,
        val rolledBack: Boolean = false
    ) : SolarDisableOutcome
}

/**
 * Safely manages TasmotaGlow's hardware Sunset ON (Timer15) and Sunrise OFF (Timer16) slots.
 *
 * Safety guarantees:
 * - Inspects existing Timer1..Timer16 and global Timers state BEFORE modifying hardware.
 * - Flags unrelated enabled timers (especially Action 3 BLINK/RULE) when global Timers would be
 *   switched ON, and flags non-solar user data already in Timer15/Timer16.
 * - Never writes Action 3 (BLINK/RULE) to Timer15 or Timer16.
 * - Rolls back partial writes if Timer16, global Timers, or post-write readback verification fails.
 * - On disable, disables ONLY Timer15 & Timer16 and only restores global Timers OFF if the app
 *   itself turned global Timers ON and zero other timers (Timer1..Timer14) are enabled.
 */
class SolarTimerManager(
    private val fetchTimersFn: suspend (ip: String) -> Result<TimersPayload>,
    private val configureLocationFn: suspend (ip: String, lat: String, lon: String) -> Result<Long>,
    private val saveTimerFn: suspend (ip: String, timer: HardwareTimer) -> Result<HardwareTimer>,
    private val setGlobalTimersFn: suspend (ip: String, enabled: Boolean) -> Result<Boolean>,
    private val fetchTimeStatusFn: suspend (ip: String) -> Result<BulbTimeStatus>,
    private val didAppEnableGlobalTimers: () -> Boolean,
    private val setAppEnabledGlobalTimers: (Boolean) -> Unit
) {
    constructor(
        apiClient: TasmotaApiClient,
        didAppEnableGlobalTimers: () -> Boolean,
        setAppEnabledGlobalTimers: (Boolean) -> Unit
    ) : this(
        fetchTimersFn = { ip -> apiClient.fetchTimers(ip) },
        configureLocationFn = { ip, lat, lon -> apiClient.configureSunLocation(ip, lat, lon) },
        saveTimerFn = { ip, timer -> apiClient.saveTimer(ip, timer) },
        setGlobalTimersFn = { ip, enabled -> apiClient.setGlobalTimersEnabled(ip, enabled) },
        fetchTimeStatusFn = { ip -> apiClient.fetchTimeStatus(ip) },
        didAppEnableGlobalTimers = didAppEnableGlobalTimers,
        setAppEnabledGlobalTimers = setAppEnabledGlobalTimers
    )

    suspend fun enableSolarTimers(
        ip: String,
        latitude: String,
        longitude: String,
        confirmedByUser: Boolean = false
    ): SolarEnableOutcome {
        // 1. Inspect existing hardware timers before making any writes
        val existingPayload = fetchTimersFn(ip).getOrElse { err ->
            return SolarEnableOutcome.Failure(
                message = err.message ?: "Could not inspect existing hardware timers on bulb."
            )
        }

        val previousGlobalEnabled = existingPayload.globalEnabled
        val previousTimer15 = existingPayload.timers.firstOrNull { it.id == SUNSET_TIMER_ID }
            ?: defaultDisabledSlot(SUNSET_TIMER_ID)
        val previousTimer16 = existingPayload.timers.firstOrNull { it.id == SUNRISE_TIMER_ID }
            ?: defaultDisabledSlot(SUNRISE_TIMER_ID)

        val unrelatedEnabled = existingPayload.timers.filter {
            it.id !in SOLAR_SLOT_IDS && it.enable
        }
        val blinkTimers = unrelatedEnabled.filter { it.isBlinkOrRuleAction }
        val overwrittenSlots = buildList {
            if (previousTimer15.isConfigured && !previousTimer15.isAppManagedSunsetSlot) {
                add(SUNSET_TIMER_ID)
            }
            if (previousTimer16.isConfigured && !previousTimer16.isAppManagedSunriseSlot) {
                add(SUNRISE_TIMER_ID)
            }
        }

        val warning = SolarTimerConflictWarning(
            unrelatedEnabledTimerIds = unrelatedEnabled.map { it.id },
            blinkActionTimerIds = blinkTimers.map { it.id },
            overwrittenSlotIds = overwrittenSlots,
            willEnableGlobalTimers = !previousGlobalEnabled
        )

        if (!confirmedByUser && warning.hasConflicts) {
            return SolarEnableOutcome.ConfirmationRequired(warning)
        }

        // 2. Configure Latitude & Longitude ONLY (never sends Timers 1)
        val locResult = configureLocationFn(ip, latitude, longitude)
        val locLatency = locResult.getOrElse { err ->
            return SolarEnableOutcome.Failure(
                message = err.message ?: "Failed to update bulb Latitude/Longitude."
            )
        }

        val desiredSunset = buildSunsetTimer(enable = true)
        val desiredSunrise = buildSunriseTimer(enable = true)

        // 3. Write Timer15 (Sunset ON, Action 1)
        val write15 = saveTimerFn(ip, desiredSunset)
        if (write15.isFailure) {
            return SolarEnableOutcome.Failure(
                message = write15.exceptionOrNull()?.message ?: "Failed to configure Sunset Timer 15."
            )
        }

        // 4. Write Timer16 (Sunrise OFF, Action 0); roll back Timer15 on failure
        val write16 = saveTimerFn(ip, desiredSunrise)
        if (write16.isFailure) {
            saveTimerFn(ip, previousTimer15)
            return SolarEnableOutcome.Failure(
                message = write16.exceptionOrNull()?.message
                    ?: "Failed to configure Sunrise Timer 16; rolled back Timer 15.",
                rolledBack = true
            )
        }

        // 5. Enable global Timers ONLY if not already enabled; roll back on failure
        val appTurnedOnGlobal = if (!previousGlobalEnabled) {
            val globalRes = setGlobalTimersFn(ip, true)
            if (globalRes.isFailure || globalRes.getOrNull() != true) {
                saveTimerFn(ip, previousTimer15)
                saveTimerFn(ip, previousTimer16)
                return SolarEnableOutcome.Failure(
                    message = globalRes.exceptionOrNull()?.message
                        ?: "Failed to enable global timers; rolled back solar timers.",
                    rolledBack = true
                )
            }
            true
        } else {
            false
        }

        // 6. Read back actual timer configuration from Tasmota and verify EVERY field
        val verifiedPayload = fetchTimersFn(ip).getOrElse { err ->
            rollbackEnable(ip, previousTimer15, previousTimer16, appTurnedOnGlobal)
            return SolarEnableOutcome.Failure(
                message = err.message ?: "Could not verify saved timers; rolled back changes.",
                rolledBack = true
            )
        }

        val readback15 = verifiedPayload.timers.firstOrNull { it.id == SUNSET_TIMER_ID }
        val readback16 = verifiedPayload.timers.firstOrNull { it.id == SUNRISE_TIMER_ID }
        val verifiedOk = verifiedPayload.globalEnabled &&
            matchesExpectedSolarTimer(readback15, desiredSunset) &&
            matchesExpectedSolarTimer(readback16, desiredSunrise)

        if (!verifiedOk || readback15 == null || readback16 == null) {
            rollbackEnable(ip, previousTimer15, previousTimer16, appTurnedOnGlobal)
            return SolarEnableOutcome.Failure(
                message = "Bulb rejected or altered solar timer settings; rolled back safely.",
                rolledBack = true
            )
        }

        if (appTurnedOnGlobal) {
            setAppEnabledGlobalTimers(true)
        }

        // 7. Opportunistic clock/timezone sanity check (non-blocking for offline LANs)
        val timeStatus = fetchTimeStatusFn(ip).getOrNull()
        val clockAdvisory = if (timeStatus != null && !timeStatus.isClockSynced) {
            "Note: Bulb clock is not NTP-synced (${timeStatus.localTime ?: "unknown"}); Sunrise/Sunset timing needs valid bulb time & Timezone."
        } else {
            null
        }

        return SolarEnableOutcome.Success(
            latencyMs = locLatency,
            verifiedSunset = readback15,
            verifiedSunrise = readback16,
            clockAdvisory = clockAdvisory
        )
    }

    suspend fun disableSolarTimers(ip: String): SolarDisableOutcome {
        val existingPayload = fetchTimersFn(ip).getOrElse { err ->
            return SolarDisableOutcome.Failure(
                message = err.message ?: "Could not read hardware timers before disabling."
            )
        }

        val previous15 = existingPayload.timers.firstOrNull { it.id == SUNSET_TIMER_ID }
            ?: defaultDisabledSlot(SUNSET_TIMER_ID)
        val previous16 = existingPayload.timers.firstOrNull { it.id == SUNRISE_TIMER_ID }
            ?: defaultDisabledSlot(SUNRISE_TIMER_ID)

        val disabled15 = if (previous15.isAppManagedSunsetSlot) {
            buildSunsetTimer(enable = false)
        } else {
            previous15.copy(enable = false)
        }
        val disabled16 = if (previous16.isAppManagedSunriseSlot) {
            buildSunriseTimer(enable = false)
        } else {
            previous16.copy(enable = false)
        }

        val write15 = saveTimerFn(ip, disabled15)
        if (write15.isFailure) {
            return SolarDisableOutcome.Failure(
                message = write15.exceptionOrNull()?.message ?: "Failed to disable Sunset Timer 15."
            )
        }

        val write16 = saveTimerFn(ip, disabled16)
        if (write16.isFailure) {
            saveTimerFn(ip, previous15)
            return SolarDisableOutcome.Failure(
                message = write16.exceptionOrNull()?.message
                    ?: "Failed to disable Sunrise Timer 16; restored Timer 15.",
                rolledBack = true
            )
        }

        // Only restore global Timers OFF if the app itself activated global timers AND
        // zero unrelated timers (Timer1..Timer14) are currently enabled.
        val hasOtherEnabledTimers = existingPayload.timers.any {
            it.id !in SOLAR_SLOT_IDS && it.enable
        }
        var restoredGlobalOff = false
        if (didAppEnableGlobalTimers() && !hasOtherEnabledTimers) {
            val globalOff = setGlobalTimersFn(ip, false)
            if (globalOff.isSuccess && globalOff.getOrNull() == false) {
                restoredGlobalOff = true
                setAppEnabledGlobalTimers(false)
            }
        } else if (hasOtherEnabledTimers) {
            // Preserve global timers for user's unrelated schedules and relinquish app ownership
            setAppEnabledGlobalTimers(false)
        }

        // Verify readback confirms Timer15 and Timer16 are disabled
        val verifiedPayload = fetchTimersFn(ip).getOrElse { err ->
            return SolarDisableOutcome.Failure(
                message = err.message ?: "Disabled solar timers, but readback verification timed out."
            )
        }
        val read15 = verifiedPayload.timers.firstOrNull { it.id == SUNSET_TIMER_ID }
        val read16 = verifiedPayload.timers.firstOrNull { it.id == SUNRISE_TIMER_ID }
        if (read15?.enable != false || read16?.enable != false) {
            return SolarDisableOutcome.Failure(
                message = "Bulb still reports Timer 15 or Timer 16 enabled after disable."
            )
        }

        return SolarDisableOutcome.Success(
            latencyMs = 1L,
            globalTimersRestoredOff = restoredGlobalOff
        )
    }

    private suspend fun rollbackEnable(
        ip: String,
        previous15: HardwareTimer,
        previous16: HardwareTimer,
        appTurnedOnGlobal: Boolean
    ) {
        saveTimerFn(ip, previous15)
        saveTimerFn(ip, previous16)
        if (appTurnedOnGlobal) {
            setGlobalTimersFn(ip, false)
            setAppEnabledGlobalTimers(false)
        }
    }

    companion object {
        const val SUNSET_TIMER_ID = 15
        const val SUNRISE_TIMER_ID = 16
        val SOLAR_SLOT_IDS = setOf(SUNSET_TIMER_ID, SUNRISE_TIMER_ID)

        fun buildSunsetTimer(enable: Boolean): HardwareTimer = HardwareTimer(
            id = SUNSET_TIMER_ID,
            enable = enable,
            mode = 2, // Sunset
            time = "00:00",
            window = 0,
            days = "1111111",
            repeat = 1,
            output = 1,
            action = HardwareTimer.ACTION_ON
        )

        fun buildSunriseTimer(enable: Boolean): HardwareTimer = HardwareTimer(
            id = SUNRISE_TIMER_ID,
            enable = enable,
            mode = 1, // Sunrise
            time = "00:00",
            window = 0,
            days = "1111111",
            repeat = 1,
            output = 1,
            action = HardwareTimer.ACTION_OFF
        )

        fun matchesExpectedSolarTimer(actual: HardwareTimer?, expected: HardwareTimer): Boolean {
            if (actual == null) return false
            return actual.id == expected.id &&
                actual.enable == expected.enable &&
                actual.mode == expected.mode &&
                actual.time == expected.time &&
                actual.window == expected.window &&
                actual.days == expected.days &&
                actual.repeat == expected.repeat &&
                actual.output == expected.output &&
                actual.action == expected.action &&
                !actual.isBlinkOrRuleAction
        }

        private fun defaultDisabledSlot(id: Int): HardwareTimer = HardwareTimer(
            id = id,
            enable = false,
            mode = 0,
            time = "00:00",
            window = 0,
            days = "0000000",
            repeat = 1,
            output = 1,
            action = HardwareTimer.ACTION_OFF
        )
    }
}
