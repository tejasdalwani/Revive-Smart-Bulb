package com.example.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.ambilight.AmbilightStateHolder
import com.example.audio.MusicSyncStateHolder
import com.example.dance.DancePartyStateHolder
import com.example.data.network.BulbCommandCoordinator
import com.example.data.network.TasmotaApiClient
import com.example.data.prefs.BulbPreferences
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager job (every 30 minutes) that smoothly updates the bulb's white CT
 * to match the Circadian Rhythm schedule — serialized via [BulbCommandCoordinator] so it
 * never races with manual UI actions, never interrupts dynamic modes or RGB/static scenes,
 * avoids duplicate CT commands, and retries cleanly on transient Wi-Fi errors.
 */
class CircadianWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = BulbPreferences(applicationContext)
        val ip = prefs.getBulbIp()
        val apiClient = TasmotaApiClient()

        val outcome = CircadianSyncExecutor.execute(
            coordinator = BulbCommandCoordinator.shared,
            isCircadianEnabled = { prefs.isCircadianEnabled() },
            isDynamicModeActive = {
                DancePartyStateHolder.state.value.isActive ||
                    AmbilightStateHolder.state.value.isActive ||
                    MusicSyncStateHolder.state.value.isActive
            },
            hasActiveManualSceneOverride = { activeStaticSceneOverride },
            hourOfDay = CircadianSchedule.currentHourOfDay(),
            fetchStatus = { apiClient.syncStatus(ip).map { it.first } },
            sendCtCommand = { cmd -> apiClient.executeCommand(ip, cmd).map { Unit } }
        )

        return when (outcome) {
            is CircadianSyncOutcome.TransientNetworkError -> {
                if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
            }
            else -> Result.success()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "tasmota_circadian_sync"
        private const val MAX_RETRY_ATTEMPTS = 3

        /**
         * Tracks whether the user explicitly activated a static scene (e.g. Movie Night, Reading)
         * during this session so periodic Circadian ticks do not override it until cleared.
         */
        @Volatile
        var activeStaticSceneOverride: Boolean = false

        /**
         * Schedules a single unique periodic Circadian worker every 30 minutes.
         *
         * @param delayInitialRun When true (default on user toggle ON), sets a 30-minute initial
         * delay so the worker does not duplicate the immediate sync performed by the ViewModel.
         */
        fun schedule(context: Context, delayInitialRun: Boolean = true) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val builder = PeriodicWorkRequestBuilder<CircadianWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)

            if (delayInitialRun) {
                builder.setInitialDelay(30, TimeUnit.MINUTES)
            }

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    if (delayInitialRun) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                    builder.build()
                )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
