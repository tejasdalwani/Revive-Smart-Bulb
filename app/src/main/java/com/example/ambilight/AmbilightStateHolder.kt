package com.example.ambilight

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class AmbilightState(
    val isActive: Boolean = false,
    val lastHex: String = "38BDF8",
    val framesSynced: Long = 0L,
    val statusError: String? = null
)

/**
 * Shared thread-safe state bridge between [ScreenAmbilightService] and [com.example.ui.viewmodel.TasmotaViewModel].
 */
object AmbilightStateHolder {
    private val _state = MutableStateFlow(AmbilightState())
    val state: StateFlow<AmbilightState> = _state.asStateFlow()

    fun markStarted() {
        _state.update {
            it.copy(
                isActive = true,
                framesSynced = 0L,
                statusError = null
            )
        }
    }

    fun updateCapturedColor(hex6: String) {
        _state.update { current ->
            if (!current.isActive) return@update current
            current.copy(
                lastHex = hex6,
                framesSynced = current.framesSynced + 1L,
                statusError = null
            )
        }
    }

    fun reportError(message: String) {
        _state.update { it.copy(statusError = message) }
    }

    fun markStopped(errorMessage: String? = null) {
        _state.update {
            it.copy(
                isActive = false,
                statusError = errorMessage
            )
        }
    }
}
