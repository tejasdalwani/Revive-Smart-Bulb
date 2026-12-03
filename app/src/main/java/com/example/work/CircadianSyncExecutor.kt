package com.example.work

import com.example.data.model.BulbStatePatch
import com.example.data.model.LightMode
import com.example.data.network.AutomationExecutionResult
import com.example.data.network.BulbCommandCoordinator
import kotlin.math.abs

sealed interface CircadianSyncOutcome {
    data class Applied(val targetCt: Int) : CircadianSyncOutcome
    data class SkippedAlreadyAtTarget(val currentCt: Int) : CircadianSyncOutcome
    data object SkippedDisabled : CircadianSyncOutcome
    data object SkippedDynamicModeActive : CircadianSyncOutcome
    data object SkippedBulbOff : CircadianSyncOutcome
    data object SkippedHardwareScheme : CircadianSyncOutcome
    data object SkippedManualRgbOrScene : CircadianSyncOutcome
    data object SkippedUserPriority : CircadianSyncOutcome
    data class TransientNetworkError(val message: String) : CircadianSyncOutcome
}

/**
 * Shared, unit-testable Circadian CT synchronization executor used by both [CircadianWorker]
 * and [com.example.ui.viewmodel.TasmotaViewModel].
 *
 * Guarantees:
 * - Serialized through [BulbCommandCoordinator] with explicit user-command priority.
 * - Never sends CT when bulb is OFF.
 * - Never interrupts Dance Party, Music Sync, Screen Ambilight, or hardware Schemes.
 * - Never overrides manual RGB color mode or an active user-selected static scene.
 * - Skips redundant CT commands when the bulb is already at the target CT.
 * - Surfaces transient HTTP/network failures so WorkManager can retry cleanly.
 */
object CircadianSyncExecutor {

    private const val CT_TOLERANCE = 2

    suspend fun execute(
        coordinator: BulbCommandCoordinator,
        isCircadianEnabled: () -> Boolean,
        isDynamicModeActive: () -> Boolean,
        hasActiveManualSceneOverride: () -> Boolean,
        hourOfDay: Int,
        fetchStatus: suspend () -> Result<BulbStatePatch>,
        sendCtCommand: suspend (rawCommand: String) -> Result<Unit>
    ): CircadianSyncOutcome {
        if (!isCircadianEnabled()) return CircadianSyncOutcome.SkippedDisabled
        if (isDynamicModeActive()) return CircadianSyncOutcome.SkippedDynamicModeActive
        if (hasActiveManualSceneOverride()) return CircadianSyncOutcome.SkippedManualRgbOrScene

        val targetCt = CircadianSchedule.targetCtForHour(hourOfDay)

        val execResult = coordinator.runAutomationCommand(
            guard = {
                isCircadianEnabled() && !isDynamicModeActive() && !hasActiveManualSceneOverride()
            },
            block = { epochAtStart ->
                val statusResult = fetchStatus()
                val status = statusResult.getOrElse { err ->
                    return@runAutomationCommand CircadianSyncOutcome.TransientNetworkError(
                        err.message ?: "Failed to read bulb status for Circadian sync"
                    )
                }

                // Re-check guards & user priority after the Status 11 network round-trip
                if (coordinator.hasUserActedSince(epochAtStart)) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedUserPriority
                }
                if (!isCircadianEnabled()) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedDisabled
                }
                if (isDynamicModeActive()) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedDynamicModeActive
                }
                if (hasActiveManualSceneOverride()) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedManualRgbOrScene
                }
                if (status.isPoweredOn != true) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedBulbOff
                }
                if ((status.scheme ?: 0) != 0) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedHardwareScheme
                }
                // Never override a manually selected RGB color with White CT
                if (status.mode != LightMode.WHITE) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedManualRgbOrScene
                }
                // Avoid unnecessary repeated CT commands if target is already applied
                val currentCt = status.ct
                if (currentCt != null && abs(currentCt - targetCt) <= CT_TOLERANCE) {
                    return@runAutomationCommand CircadianSyncOutcome.SkippedAlreadyAtTarget(currentCt)
                }

                val sendResult = sendCtCommand("Backlog Fade 1; Speed 5; CT $targetCt")
                sendResult.fold(
                    onSuccess = { CircadianSyncOutcome.Applied(targetCt) },
                    onFailure = { err ->
                        CircadianSyncOutcome.TransientNetworkError(
                            err.message ?: "Failed to send Circadian CT update"
                        )
                    }
                )
            }
        )

        return when (execResult) {
            is AutomationExecutionResult.Executed -> execResult.value
            AutomationExecutionResult.SkippedDueToUserPriority -> CircadianSyncOutcome.SkippedUserPriority
            AutomationExecutionResult.SkippedByGuard -> {
                when {
                    !isCircadianEnabled() -> CircadianSyncOutcome.SkippedDisabled
                    isDynamicModeActive() -> CircadianSyncOutcome.SkippedDynamicModeActive
                    else -> CircadianSyncOutcome.SkippedManualRgbOrScene
                }
            }
        }
    }
}
