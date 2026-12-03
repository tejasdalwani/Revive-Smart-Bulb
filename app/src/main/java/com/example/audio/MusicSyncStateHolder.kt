package com.example.audio

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AudioSyncSource {
    PHONE_AUDIO,
    MICROPHONE
}

@Immutable
data class MusicSyncState(
    val isActive: Boolean = false,
    val source: AudioSyncSource? = null,
    val sensitivity: Float = 0.62f,
    val currentLevel: Float = 0f,
    val beatCount: Long = 0L,
    val lastBeatHex: String = "FF0055",
    val lastBeatDimmer: Int = 85,
    val statusError: String? = null
)

/**
 * Shared thread-safe state bridge between [MusicSyncService] and [com.example.ui.viewmodel.TasmotaViewModel].
 */
object MusicSyncStateHolder {
    private val _state = MutableStateFlow(MusicSyncState())
    val state: StateFlow<MusicSyncState> = _state.asStateFlow()

    fun setSensitivity(value: Float) {
        _state.update { it.copy(sensitivity = value.coerceIn(0f, 1f)) }
    }

    fun markStarted(source: AudioSyncSource) {
        _state.update {
            it.copy(
                isActive = true,
                source = source,
                currentLevel = 0f,
                beatCount = 0L,
                statusError = null
            )
        }
    }

    fun updateAudioFrame(level: Float, beatHex: String?, beatDimmer: Int?) {
        _state.update { current ->
            if (!current.isActive) return@update current
            if (beatHex != null && beatDimmer != null) {
                current.copy(
                    currentLevel = level,
                    beatCount = current.beatCount + 1L,
                    lastBeatHex = beatHex,
                    lastBeatDimmer = beatDimmer,
                    statusError = null
                )
            } else {
                current.copy(currentLevel = level)
            }
        }
    }

    fun reportError(message: String) {
        _state.update { it.copy(statusError = message) }
    }

    fun markStopped(errorMessage: String? = null) {
        _state.update {
            it.copy(
                isActive = false,
                source = null,
                currentLevel = 0f,
                statusError = errorMessage
            )
        }
    }
}
