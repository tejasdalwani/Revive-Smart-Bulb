package com.example.data.network

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

sealed interface AutomationExecutionResult<out T> {
    data class Executed<T>(val value: T) : AutomationExecutionResult<T>
    data object SkippedDueToUserPriority : AutomationExecutionResult<Nothing>
    data object SkippedByGuard : AutomationExecutionResult<Nothing>
}

/**
 * Shared application-level command coordinator that prevents WorkManager automation
 * (such as CircadianWorker) from racing with or overriding explicit user actions.
 *
 * Guarantees:
 * - Explicit user commands always bump [userActionEpoch] immediately and take priority.
 * - Automation commands serialize behind active user commands and abort cleanly if a user
 *   command occurred before or during acquisition.
 * - No two mutating commands from UI vs WorkManager overlap on the ESP8266 web server.
 */
class BulbCommandCoordinator {
    private val commandMutex = Mutex()
    private val userActionEpoch = AtomicLong(0L)

    fun currentUserEpoch(): Long = userActionEpoch.get()

    /**
     * Marks that a user-initiated action occurred, invalidating any pending automation
     * or stale Status 11 sync started earlier.
     */
    fun notifyUserInteraction(): Long = userActionEpoch.incrementAndGet()

    /**
     * Executes an explicit user command with priority over background automation.
     */
    suspend fun <T> runUserCommand(block: suspend () -> T): T {
        userActionEpoch.incrementAndGet()
        return commandMutex.withLock {
            block()
        }
    }

    /**
     * Executes a background automation command (e.g. CircadianWorker) ONLY if no explicit
     * user action occurred while waiting and [guard] returns true inside the critical section.
     */
    suspend fun <T> runAutomationCommand(
        guard: suspend () -> Boolean = { true },
        block: suspend (epochAtStart: Long) -> T
    ): AutomationExecutionResult<T> {
        val epochBeforeWait = userActionEpoch.get()
        return commandMutex.withLock {
            if (userActionEpoch.get() != epochBeforeWait) {
                return@withLock AutomationExecutionResult.SkippedDueToUserPriority
            }
            if (!guard()) {
                return@withLock AutomationExecutionResult.SkippedByGuard
            }
            val result = block(epochBeforeWait)
            AutomationExecutionResult.Executed(result)
        }
    }

    fun hasUserActedSince(epoch: Long): Boolean = userActionEpoch.get() != epoch

    companion object {
        val shared: BulbCommandCoordinator = BulbCommandCoordinator()
    }
}
