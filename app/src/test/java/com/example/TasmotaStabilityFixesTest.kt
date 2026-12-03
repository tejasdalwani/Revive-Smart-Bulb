package com.example

import com.example.data.model.BulbStatePatch
import com.example.data.model.HardwareTimer
import com.example.data.model.LightMode
import com.example.data.model.TimersPayload
import com.example.data.network.ActiveWifiNetworkHolder
import com.example.data.network.BulbCommandCoordinator
import com.example.data.network.BulbTimeStatus
import com.example.data.network.ReconnectionSyncController
import com.example.data.network.SolarDisableOutcome
import com.example.data.network.SolarEnableOutcome
import com.example.data.network.SolarTimerManager
import com.example.data.network.TasmotaApiClient
import com.example.work.CircadianSyncExecutor
import com.example.work.CircadianSyncOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Pure JVM unit tests covering Bug 1 (Wi-Fi reconnection & stale socket/response handling)
 * and Bug 2 (Circadian Rhythm safety, command priority, and Hardware Timer safety).
 *
 * NOTE: These are deterministic simulated JVM unit tests (not physical hardware tests).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TasmotaStabilityFixesTest {

    // =========================================================================
    // BUG 1: WI-FI RECONNECTION, BACKOFF, CANCELLATION & STALE RESPONSE GUARDS
    // =========================================================================

    @Test
    fun wifiReconnect_retriesWithBoundedExponentialBackoffAndRecoversAfterDelayedDhcp() = runTest {
        val controller = ReconnectionSyncController(listOf(250L, 500L, 1_000L, 2_000L))
        val attemptTimes = mutableListOf<Long>()
        var successValue: String? = null
        var failureError: Throwable? = null

        // Simulate initial Wi-Fi onAvailable where attempts 0 & 1 fail (DHCP/route not ready)
        // and attempt 2 succeeds after 250ms + 500ms backoff.
        controller.launchSync(
            scope = this,
            withExponentialBackoff = true,
            executeAttempt = { attempt ->
                attemptTimes.add(testScheduler.currentTime)
                if (attempt < 2) {
                    Result.failure(IOException("Route not ready (attempt $attempt)"))
                } else {
                    Result.success("CONNECTED_AFTER_RECONNECT")
                }
            },
            onSuccess = { successValue = it },
            onFailure = { failureError = it }
        )

        advanceUntilIdle()

        assertEquals(listOf(0L, 250L, 750L), attemptTimes)
        assertEquals("CONNECTED_AFTER_RECONNECT", successValue)
        assertEquals(null, failureError)
    }

    @Test
    fun wifiReconnect_repeatedDisconnectAndReconnectCyclesRecoverWithoutAppRestart() = runTest {
        val controller = ReconnectionSyncController(listOf(250L, 500L, 1_000L, 2_000L))
        val successes = mutableListOf<String>()

        // Cycle 1: initial connection succeeds
        controller.launchSync(
            scope = this,
            withExponentialBackoff = false,
            executeAttempt = { Result.success("cycle1_ok") },
            onSuccess = { successes.add(it) },
            onFailure = { throw AssertionError("Cycle 1 should succeed", it) }
        )
        advanceUntilIdle()
        assertEquals(listOf("cycle1_ok"), successes)

        // Disconnect while an in-flight sync is hanging -> cancelActiveSync must cancel it
        var staleCompleted = false
        controller.launchSync(
            scope = this,
            withExponentialBackoff = true,
            executeAttempt = {
                delay(5_000L)
                Result.success("stale_before_disconnect")
            },
            onSuccess = { staleCompleted = true },
            onFailure = { staleCompleted = true }
        )
        advanceTimeBy(100L)
        controller.cancelActiveSync()
        advanceUntilIdle()
        assertFalse("Cancelled pre-disconnect sync must never deliver stale result", staleCompleted)

        // Cycle 2: reconnect after returning home (e.g. mobile data / offline router handoff)
        controller.launchSync(
            scope = this,
            withExponentialBackoff = true,
            executeAttempt = { attempt ->
                if (attempt == 0) Result.failure(IOException("Transient socket reset"))
                else Result.success("cycle2_recovered")
            },
            onSuccess = { successes.add(it) },
            onFailure = { throw AssertionError("Cycle 2 should recover", it) }
        )
        advanceUntilIdle()

        // Cycle 3: second disconnect & reconnect cycle
        controller.cancelActiveSync()
        controller.launchSync(
            scope = this,
            withExponentialBackoff = true,
            executeAttempt = { Result.success("cycle3_recovered") },
            onSuccess = { successes.add(it) },
            onFailure = { throw AssertionError("Cycle 3 should recover", it) }
        )
        advanceUntilIdle()

        assertEquals(listOf("cycle1_ok", "cycle2_recovered", "cycle3_recovered"), successes)
    }

    @Test
    fun wifiSync_rapidRepeatedRefreshTapsCancelPreviousJobSoOnlyLatestApplies() = runTest {
        val controller = ReconnectionSyncController(listOf(250L, 500L))
        val appliedResults = mutableListOf<String>()

        controller.launchSync(
            scope = this,
            withExponentialBackoff = false,
            executeAttempt = {
                delay(400L)
                Result.success("stale_refresh_1")
            },
            onSuccess = { appliedResults.add(it) },
            onFailure = {}
        )
        advanceTimeBy(100L)

        controller.launchSync(
            scope = this,
            withExponentialBackoff = false,
            executeAttempt = {
                delay(400L)
                Result.success("stale_refresh_2")
            },
            onSuccess = { appliedResults.add(it) },
            onFailure = {}
        )
        advanceTimeBy(100L)

        controller.launchSync(
            scope = this,
            withExponentialBackoff = false,
            executeAttempt = {
                delay(50L)
                Result.success("latest_refresh_3")
            },
            onSuccess = { appliedResults.add(it) },
            onFailure = {}
        )
        advanceUntilIdle()

        assertEquals(listOf("latest_refresh_3"), appliedResults)
    }

    @Test
    fun wifiSync_explicitUserActionPreventsInFlightStatusResponseFromOverwritingUiState() = runTest {
        val controller = ReconnectionSyncController()
        val gate = CompletableDeferred<Unit>()
        var staleUiApplied = false

        controller.launchSync(
            scope = this,
            withExponentialBackoff = false,
            executeAttempt = {
                gate.await()
                Result.success("old_status_11_before_user_tap")
            },
            onSuccess = { staleUiApplied = true },
            onFailure = {}
        )
        runCurrent()

        // User changes bulb color/power while Status 11 is still in flight
        controller.markUserStateMutation()
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(
            "In-flight Status 11 started before a user mutation must never overwrite newer UI state",
            staleUiApplied
        )
    }

    @Test
    fun activeWifiNetworkHolder_bumpGenerationForcesOkHttpClientRebuild() {
        ActiveWifiNetworkHolder.reset()
        val gen1 = ActiveWifiNetworkHolder.current().generation
        ActiveWifiNetworkHolder.bumpGeneration()
        val gen2 = ActiveWifiNetworkHolder.current().generation
        assertTrue("Generation must monotonically advance on Wi-Fi transitions", gen2 > gen1)

        // Default client configuration preserves required timeouts & retry policy
        val client = TasmotaApiClient.defaultClient()
        assertEquals(3_000, client.connectTimeoutMillis)
        assertEquals(4_000, client.readTimeoutMillis)
        assertTrue(client.retryOnConnectionFailure)
    }

    // =========================================================================
    // BUG 2A: CIRCADIAN RHYTHM EXECUTION, GUARDS, AND USER PRIORITY
    // =========================================================================

    @Test
    fun circadian_enabledWhileBulbOnWhiteMode_appliesExactTargetCt() = runTest {
        val coordinator = BulbCommandCoordinator()
        val sentCommands = mutableListOf<String>()

        val outcome = CircadianSyncExecutor.execute(
            coordinator = coordinator,
            isCircadianEnabled = { true },
            isDynamicModeActive = { false },
            hasActiveManualSceneOverride = { false },
            hourOfDay = 21, // Night -> CT 480
            fetchStatus = {
                Result.success(
                    BulbStatePatch(
                        isPoweredOn = true,
                        mode = LightMode.WHITE,
                        ct = 220,
                        scheme = 0
                    )
                )
            },
            sendCtCommand = { cmd ->
                sentCommands.add(cmd)
                Result.success(Unit)
            }
        )

        assertEquals(CircadianSyncOutcome.Applied(480), outcome)
        assertEquals(listOf("Backlog Fade 1; Speed 5; CT 480"), sentCommands)
    }

    @Test
    fun circadian_skipsWhenBulbOff_RgbMode_StaticScene_DynamicMode_Scheme_OrAlreadyAtTarget() = runTest {
        val coordinator = BulbCommandCoordinator()
        val sentCommands = mutableListOf<String>()
        val sendStub: suspend (String) -> Result<Unit> = { cmd ->
            sentCommands.add(cmd)
            Result.success(Unit)
        }

        // 1. Disabled
        assertEquals(
            CircadianSyncOutcome.SkippedDisabled,
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { false },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 12,
                fetchStatus = { throw AssertionError("Should not query bulb when disabled") },
                sendCtCommand = sendStub
            )
        )

        // 2. Bulb OFF
        assertEquals(
            CircadianSyncOutcome.SkippedBulbOff,
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 12,
                fetchStatus = { Result.success(BulbStatePatch(isPoweredOn = false, mode = LightMode.WHITE, ct = 400, scheme = 0)) },
                sendCtCommand = sendStub
            )
        )

        // 3. Manual RGB color active
        assertEquals(
            CircadianSyncOutcome.SkippedManualRgbOrScene,
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 12,
                fetchStatus = { Result.success(BulbStatePatch(isPoweredOn = true, mode = LightMode.RGB, rgbHex = "FF0080", scheme = 0)) },
                sendCtCommand = sendStub
            )
        )

        // 4. Static Scene override active (e.g. Movie Night / Reading / Relax / Party)
        assertEquals(
            CircadianSyncOutcome.SkippedManualRgbOrScene,
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { true },
                hourOfDay = 12,
                fetchStatus = { throw AssertionError("Should skip before network call when manual scene override is active") },
                sendCtCommand = sendStub
            )
        )

        // 5. Dynamic mode active (Dance Party / Music Sync / Screen Ambilight)
        assertEquals(
            CircadianSyncOutcome.SkippedDynamicModeActive,
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { true },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 12,
                fetchStatus = { throw AssertionError("Should skip before network call when dynamic mode is active") },
                sendCtCommand = sendStub
            )
        )

        // 6. Hardware Scheme running
        assertEquals(
            CircadianSyncOutcome.SkippedHardwareScheme,
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 12,
                fetchStatus = { Result.success(BulbStatePatch(isPoweredOn = true, mode = LightMode.WHITE, ct = 350, scheme = 2)) },
                sendCtCommand = sendStub
            )
        )

        // 7. Already at target CT (Midday = 160)
        assertEquals(
            CircadianSyncOutcome.SkippedAlreadyAtTarget(160),
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 12,
                fetchStatus = { Result.success(BulbStatePatch(isPoweredOn = true, mode = LightMode.WHITE, ct = 160, scheme = 0)) },
                sendCtCommand = sendStub
            )
        )

        assertTrue("None of the guarded scenarios should send a CT command", sentCommands.isEmpty())
    }

    @Test
    fun circadian_abortsWhenUserInteractsDuringStatusReadAndReturnsRetryableErrorOnNetworkFailure() = runTest {
        val coordinator = BulbCommandCoordinator()
        val statusReadStarted = CompletableDeferred<Unit>()
        val releaseStatusRead = CompletableDeferred<Unit>()
        val sentCommands = mutableListOf<String>()

        val circadianDeferred = async {
            CircadianSyncExecutor.execute(
                coordinator = coordinator,
                isCircadianEnabled = { true },
                isDynamicModeActive = { false },
                hasActiveManualSceneOverride = { false },
                hourOfDay = 18, // Evening -> 350
                fetchStatus = {
                    statusReadStarted.complete(Unit)
                    releaseStatusRead.await()
                    Result.success(BulbStatePatch(isPoweredOn = true, mode = LightMode.WHITE, ct = 200, scheme = 0))
                },
                sendCtCommand = { cmd ->
                    sentCommands.add(cmd)
                    Result.success(Unit)
                }
            )
        }

        statusReadStarted.await()
        // User taps a button while Circadian's Status 11 is in flight
        coordinator.notifyUserInteraction()
        releaseStatusRead.complete(Unit)

        assertEquals(CircadianSyncOutcome.SkippedUserPriority, circadianDeferred.await())
        assertTrue("Circadian must NOT write CT after user interacted", sentCommands.isEmpty())

        // Transient network error must be surfaced (so CircadianWorker returns Result.retry())
        val errorOutcome = CircadianSyncExecutor.execute(
            coordinator = coordinator,
            isCircadianEnabled = { true },
            isDynamicModeActive = { false },
            hasActiveManualSceneOverride = { false },
            hourOfDay = 18,
            fetchStatus = { Result.failure(IOException("Timed out reaching 192.168.1.7")) },
            sendCtCommand = { Result.success(Unit) }
        )
        assertTrue(errorOutcome is CircadianSyncOutcome.TransientNetworkError)
    }

    // =========================================================================
    // BUG 2B: HARDWARE TIMER SAFETY, ACTION 3 DETECTION, ROLLBACK & CLEANUP
    // =========================================================================

    private class FakeTasmotaBulbHardware(
        var globalTimersEnabled: Boolean = false,
        initialTimers: List<HardwareTimer> = emptyList(),
        var clockSynced: Boolean = true
    ) {
        val timers: MutableMap<Int, HardwareTimer> = (1..16).associateWith { id ->
            initialTimers.firstOrNull { it.id == id } ?: HardwareTimer(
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
        }.toMutableMap()

        var failOnSaveTimerId: Int? = null
        var corruptReadbackTimer15Action: Int? = null
        val locationUpdates = mutableListOf<Pair<String, String>>()
        val savedTimerLog = mutableListOf<HardwareTimer>()
        val globalToggleLog = mutableListOf<Boolean>()
        var appEnabledGlobalFlag = false

        fun createManager(): SolarTimerManager = SolarTimerManager(
            fetchTimersFn = {
                val list = (1..16).map { id ->
                    val base = timers.getValue(id)
                    if (id == 15 && corruptReadbackTimer15Action != null) {
                        base.copy(action = corruptReadbackTimer15Action!!)
                    } else {
                        base
                    }
                }
                Result.success(TimersPayload(globalEnabled = globalTimersEnabled, timers = list))
            },
            configureLocationFn = { _, lat, lon ->
                // Note: Location update NEVER mutates globalTimersEnabled
                locationUpdates.add(lat to lon)
                Result.success(15L)
            },
            saveTimerFn = { _, timer ->
                if (failOnSaveTimerId == timer.id) {
                    Result.failure(IOException("Simulated HTTP drop writing Timer${timer.id}"))
                } else {
                    timers[timer.id] = timer
                    savedTimerLog.add(timer)
                    Result.success(timer)
                }
            },
            setGlobalTimersFn = { _, enabled ->
                globalTimersEnabled = enabled
                globalToggleLog.add(enabled)
                Result.success(enabled)
            },
            fetchTimeStatusFn = {
                Result.success(
                    BulbTimeStatus(
                        localTime = if (clockSynced) "2026-12-03T18:00:00" else "1970-01-01T00:05:00",
                        timezone = "+05:30",
                        sunrise = "06:32",
                        sunset = "17:41",
                        isClockSynced = clockSynced
                    )
                )
            },
            didAppEnableGlobalTimers = { appEnabledGlobalFlag },
            setAppEnabledGlobalTimers = { appEnabledGlobalFlag = it }
        )
    }

    @Test
    fun solarTimers_detectsUnrelatedAction3BlinkTimerAndRequiresUserConfirmationBeforeHardwareWrite() = runTest {
        val existingBlinkTimer = HardwareTimer(
            id = 4,
            enable = true,
            mode = 0,
            time = "19:00",
            window = 0,
            days = "1111111",
            repeat = 1,
            output = 1,
            action = HardwareTimer.ACTION_BLINK_OR_RULE // Action 3!
        )
        val bulb = FakeTasmotaBulbHardware(
            globalTimersEnabled = false,
            initialTimers = listOf(existingBlinkTimer)
        )
        val manager = bulb.createManager()

        // First attempt without confirmation must NOT write to bulb and must flag Timer 4 (Action 3)
        val firstOutcome = manager.enableSolarTimers("192.168.1.7", "21.1458", "79.0882", confirmedByUser = false)
        assertTrue(firstOutcome is SolarEnableOutcome.ConfirmationRequired)
        val warning = (firstOutcome as SolarEnableOutcome.ConfirmationRequired).warning
        assertEquals(listOf(4), warning.unrelatedEnabledTimerIds)
        assertEquals(listOf(4), warning.blinkActionTimerIds)
        assertTrue(warning.willEnableGlobalTimers)
        assertFalse("Global timers must remain OFF prior to confirmation", bulb.globalTimersEnabled)
        assertTrue("No timer writes should happen prior to confirmation", bulb.savedTimerLog.isEmpty())

        // After user explicitly confirms, Timer15 (Mode 2, Action 1) & Timer16 (Mode 1, Action 0) are written and verified
        val confirmedOutcome = manager.enableSolarTimers("192.168.1.7", "21.1458", "79.0882", confirmedByUser = true)
        assertTrue(confirmedOutcome is SolarEnableOutcome.Success)
        val success = confirmedOutcome as SolarEnableOutcome.Success
        assertEquals(2, success.verifiedSunset.mode)
        assertEquals(HardwareTimer.ACTION_ON, success.verifiedSunset.action)
        assertFalse(success.verifiedSunset.isBlinkOrRuleAction)
        assertEquals(1, success.verifiedSunrise.mode)
        assertEquals(HardwareTimer.ACTION_OFF, success.verifiedSunrise.action)
        assertFalse(success.verifiedSunrise.isBlinkOrRuleAction)
        assertTrue(bulb.globalTimersEnabled)
        assertEquals(existingBlinkTimer, bulb.timers[4])

        // Disabling Sunset/Sunrise disables ONLY Timer15 & Timer16, preserving Timer4 and keeping global Timers ON
        val disableOutcome = manager.disableSolarTimers("192.168.1.7")
        assertTrue(disableOutcome is SolarDisableOutcome.Success)
        val disabled = disableOutcome as SolarDisableOutcome.Success
        assertFalse("Global Timers must stay ON because unrelated Timer4 is still enabled", disabled.globalTimersRestoredOff)
        assertTrue(bulb.globalTimersEnabled)
        assertFalse(bulb.timers.getValue(15).enable)
        assertFalse(bulb.timers.getValue(16).enable)
        assertEquals(existingBlinkTimer, bulb.timers[4])
    }

    @Test
    fun solarTimers_restoresGlobalTimersOffOnDisableOnlyWhenAppEnabledThemAndNoOtherTimersExist() = runTest {
        val bulb = FakeTasmotaBulbHardware(globalTimersEnabled = false, clockSynced = false)
        val manager = bulb.createManager()

        // No conflicts -> succeeds immediately without confirmation dialog
        val enableOutcome = manager.enableSolarTimers("192.168.1.7", "21.1458", "79.0882", confirmedByUser = false)
        assertTrue(enableOutcome is SolarEnableOutcome.Success)
        val success = enableOutcome as SolarEnableOutcome.Success
        assertNotNull("Unsynced bulb clock should surface a non-blocking advisory", success.clockAdvisory)
        assertTrue(bulb.globalTimersEnabled)
        assertTrue(bulb.appEnabledGlobalFlag)

        // Disable -> disables Timer15 & Timer16 and restores global Timers OFF cleanly
        val disableOutcome = manager.disableSolarTimers("192.168.1.7")
        assertTrue(disableOutcome is SolarDisableOutcome.Success)
        val disabled = disableOutcome as SolarDisableOutcome.Success
        assertTrue(disabled.globalTimersRestoredOff)
        assertFalse(bulb.globalTimersEnabled)
        assertFalse(bulb.appEnabledGlobalFlag)
        assertFalse(bulb.timers.getValue(15).enable)
        assertFalse(bulb.timers.getValue(16).enable)
    }

    @Test
    fun solarTimers_doesNotTurnGlobalTimersOffIfUserAlreadyHadGlobalTimersEnabled() = runTest {
        val bulb = FakeTasmotaBulbHardware(globalTimersEnabled = true)
        val manager = bulb.createManager()

        val enableOutcome = manager.enableSolarTimers("192.168.1.7", "21.1458", "79.0882", confirmedByUser = false)
        assertTrue(enableOutcome is SolarEnableOutcome.Success)
        assertFalse("App did not enable global timers so it must not claim ownership", bulb.appEnabledGlobalFlag)

        val disableOutcome = manager.disableSolarTimers("192.168.1.7")
        assertTrue(disableOutcome is SolarDisableOutcome.Success)
        assertFalse((disableOutcome as SolarDisableOutcome.Success).globalTimersRestoredOff)
        assertTrue("Global timers must remain ON when they were already ON before app enable", bulb.globalTimersEnabled)
    }

    @Test
    fun solarTimers_rollsBackTimer15WhenTimer16WriteFails() = runTest {
        val bulb = FakeTasmotaBulbHardware(globalTimersEnabled = false)
        bulb.failOnSaveTimerId = 16
        val manager = bulb.createManager()

        val outcome = manager.enableSolarTimers("192.168.1.7", "21.1458", "79.0882", confirmedByUser = false)
        assertTrue(outcome is SolarEnableOutcome.Failure)
        val failure = outcome as SolarEnableOutcome.Failure
        assertTrue("Partial write failure must roll back Timer15", failure.rolledBack)
        assertFalse("Timer15 must be rolled back to disabled", bulb.timers.getValue(15).enable)
        assertFalse("Global timers must remain OFF after rollback", bulb.globalTimersEnabled)
    }

    @Test
    fun solarTimers_rollsBackAllWritesWhenPostWriteReadbackMismatchOccurs() = runTest {
        val bulb = FakeTasmotaBulbHardware(globalTimersEnabled = false)
        // Simulate firmware/corrupted readback reporting Action 3 instead of Action 1 on Timer15
        bulb.corruptReadbackTimer15Action = HardwareTimer.ACTION_BLINK_OR_RULE
        val manager = bulb.createManager()

        val outcome = manager.enableSolarTimers("192.168.1.7", "21.1458", "79.0882", confirmedByUser = false)
        assertTrue(outcome is SolarEnableOutcome.Failure)
        val failure = outcome as SolarEnableOutcome.Failure
        assertTrue("Readback verification failure must trigger full rollback", failure.rolledBack)
        assertFalse(bulb.timers.getValue(15).enable)
        assertFalse(bulb.timers.getValue(16).enable)
        assertFalse(bulb.globalTimersEnabled)
        assertFalse(bulb.appEnabledGlobalFlag)
    }
}
