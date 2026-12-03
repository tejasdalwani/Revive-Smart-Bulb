package com.example.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates a single active bulb synchronization / Wi-Fi reconnection job with bounded
 * exponential backoff and monotonic version guards so:
 * - Rapid refreshes or rapid Wi-Fi transitions cancel obsolete jobs and their underlying OkHttp Calls.
 * - Outdated Status 11 responses can NEVER overwrite newer UI state or explicit user actions.
 */
class ReconnectionSyncController(
    private val backoffDelaysMs: List<Long> = DEFAULT_BACKOFF_DELAYS_MS
) {
    private val lock = Any()
    private var activeJob: Job? = null
    private val syncSequence = AtomicLong(0L)
    private val stateMutationVersion = AtomicLong(0L)

    /**
     * Call whenever an explicit user action mutates bulb state (Power, Color, CT, Dimmer, Scene, Dance Party).
     * Cancels any in-flight sync job and advances the mutation version so no stale response can apply.
     */
    fun markUserStateMutation(): Long {
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = null
        }
        return stateMutationVersion.incrementAndGet()
    }

    /**
     * Cancels any active reconnection or sync job without changing user mutation version.
     */
    fun cancelActiveSync() {
        synchronized(lock) {
            activeJob?.cancel()
            activeJob = null
        }
        syncSequence.incrementAndGet()
    }

    fun <T> launchSync(
        scope: CoroutineScope,
        withExponentialBackoff: Boolean,
        initialDelayMs: Long = 0L,
        onStart: () -> Unit = {},
        executeAttempt: suspend (attemptIndex: Int) -> Result<T>,
        onSuccess: (T) -> Unit,
        onFailure: (Throwable) -> Unit
    ): Job {
        val sequenceId = syncSequence.incrementAndGet()
        val mutationAtStart = stateMutationVersion.get()

        val newJob = scope.launch {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
            }
            if (!isCurrent(sequenceId, mutationAtStart) || !isActive) return@launch

            onStart()

            val retryDelays = if (withExponentialBackoff) backoffDelaysMs else emptyList()
            val totalAttempts = 1 + retryDelays.size
            var lastError: Throwable? = null

            for (attempt in 0 until totalAttempts) {
                if (!isCurrent(sequenceId, mutationAtStart) || !isActive) return@launch

                if (attempt > 0) {
                    delay(retryDelays[attempt - 1])
                    if (!isCurrent(sequenceId, mutationAtStart) || !isActive) return@launch
                }

                val result = executeAttempt(attempt)
                if (!isCurrent(sequenceId, mutationAtStart) || !isActive) return@launch

                if (result.isSuccess) {
                    onSuccess(result.getOrThrow())
                    return@launch
                } else {
                    lastError = result.exceptionOrNull()
                }
            }

            if (isCurrent(sequenceId, mutationAtStart) && isActive && lastError != null) {
                onFailure(lastError)
            }
        }

        synchronized(lock) {
            activeJob?.cancel()
            activeJob = newJob
        }
        return newJob
    }

    private fun isCurrent(sequenceId: Long, mutationAtStart: Long): Boolean =
        syncSequence.get() == sequenceId && stateMutationVersion.get() == mutationAtStart

    companion object {
        val DEFAULT_BACKOFF_DELAYS_MS = listOf(250L, 500L, 1_000L, 2_000L)
    }
}
