package com.example.work

import android.content.Context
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
import com.example.data.network.TasmotaApiClient
import com.example.data.prefs.BulbPreferences
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager job (every 30 minutes) that smoothly updates the bulb's white CT
 * to match the Circadian Rhythm schedule — ONLY when the bulb is already ON and no dynamic mode is active.
 */
class CircadianWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = BulbPreferences(applicationContext)
        if (!prefs.isCircadianEnabled()) return Result.success()

        // Never interrupt active Dance Party, Screen Ambilight, or Music Sync
        if (DancePartyStateHolder.state.value.isActive ||
            AmbilightStateHolder.state.value.isActive ||
            MusicSyncStateHolder.state.value.isActive
        ) {
            return Result.success()
        }

        val ip = prefs.getBulbIp()
        val apiClient = TasmotaApiClient()

        val status = apiClient.syncStatus(ip).getOrNull()?.first ?: return Result.success()
        val isOn = status.isPoweredOn == true
        val runningScheme = (status.scheme ?: 0) != 0

        // Never turn on an OFF bulb or interrupt active color schemes
        if (!isOn || runningScheme) {
            return Result.success()
        }

        val targetCt = CircadianSchedule.targetCtForHour(CircadianSchedule.currentHourOfDay())
        apiClient.executeCommand(ip, "Backlog Fade 1; Speed 5; CT $targetCt")
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "tasmota_circadian_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<CircadianWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request
                )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
